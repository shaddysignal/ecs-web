package io.ecsweb.core.http

import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelFuture
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.DefaultFileRegion
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.handler.codec.DateFormatter
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.DefaultHttpResponse
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpChunkedInput
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import io.netty.handler.codec.http.cookie.Cookie
import io.netty.handler.codec.http.cookie.CookieHeaderNames
import io.netty.handler.codec.http.cookie.DefaultCookie
import io.netty.handler.codec.http.cookie.ServerCookieEncoder
import io.netty.handler.stream.ChunkedNioFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.slf4j.MDCContext
import kotlinx.coroutines.suspendCancellableCoroutine
import org.slf4j.LoggerFactory
import java.util.Date
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resumeWithException

/**
 * Bridges Netty to the ECS pipeline (ADR 0013): copies the request out of the
 * pooled buffer on the event-loop thread, runs the pipeline in [scope] off the
 * event loop, and writes the response back — `writeAndFlush` is thread-safe
 * and marshals to the channel's event loop itself.
 *
 * [zeroCopy]: file bodies go out as [DefaultFileRegion] (sendfile) — only
 * legal on plaintext HTTP/1.1, where no handler needs to see the bytes
 * (ADR 0031). TLS and h2 stream paths use chunked reads instead.
 */
internal class HttpRequestHandler(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
    private val zeroCopy: Boolean = false,
) : SimpleChannelInboundHandler<FullHttpRequest>() {

    override fun channelRead0(ctx: ChannelHandlerContext, msg: FullHttpRequest) {
        // A codec failure doesn't drop the message — it arrives with a failed
        // DecoderResult attached. Processing it would be parsing garbage
        // (ADR 0044/0047): answer 400 and drop the connection (framing is gone).
        if (!msg.decoderResult().isSuccess) {
            logger.debug("Rejecting undecodable request: {}", msg.decoderResult().cause()?.toString())
            val bad = DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1,
                HttpResponseStatus.BAD_REQUEST,
                Unpooled.EMPTY_BUFFER,
            )
            HttpUtil.setContentLength(bad, 0)
            ctx.writeAndFlush(bad).addListener(ChannelFutureListener.CLOSE)
            return
        }
        // Everything needed later must be extracted HERE: SimpleChannelInboundHandler
        // releases msg (and its pooled ByteBuf) as soon as this method returns.
        val request = HttpRequestComponent.from(msg)
        val keepAlive = HttpUtil.isKeepAlive(msg)
        // HEAD gets full pipeline treatment; only the transport strips the body (ADR 0038).
        val headRequest = request.method == HttpMethod.HEAD
        // Honor an upstream gateway's id; otherwise mint one (ADR 0020).
        val correlationId = msg.headers()[REQUEST_ID_HEADER] ?: UUID.randomUUID().toString()

        // MDCContext re-installs the id into slf4j's thread-local MDC on every
        // thread the coroutine resumes on — plain MDC.put would be lost at the
        // first suspension (ADR 0020).
        scope.launch(MDCContext(mapOf(MDC_REQUEST_ID_KEY to correlationId))) {
            val response = try {
                processor.process(request, correlationId)
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Deliberate boundary catch-all: this is where ADR 0011's
                // fail-fast pipeline errors become HTTP, whatever their type.
                logger.error("Pipeline failed for {} {}", request.method, request.path, e)
                HttpResponseComponent(
                    status = HttpStatus.INTERNAL_SERVER_ERROR,
                    body = "Internal Server Error\n",
                )
            }
            try {
                writeResponse(ctx, Exchange(response, keepAlive, correlationId, headRequest))
            } catch (e: CancellationException) {
                ctx.close() // a cancelled stream mid-write can't be completed coherently
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Headers may already be on the wire (streaming) — no error
                // response is possible; closing is the only honest signal.
                logger.debug("Write failed for {} {}: {}", request.method, request.path, e.toString())
                ctx.close()
            }
        }
    }

    /** Everything about how this exchange must be answered (user-triaged: parameter object). */
    private data class Exchange(
        val response: HttpResponseComponent,
        val keepAlive: Boolean,
        val correlationId: String,
        val headRequest: Boolean,
    )

    private suspend fun writeResponse(ctx: ChannelHandlerContext, exchange: Exchange) {
        val body = exchange.response.body
        val lastWrite = if (exchange.headRequest) {
            // HEAD, whatever the body: the headers the GET would carry
            // (Content-Length included), no body bytes, no file opened, no
            // flow collected (ADR 0038).
            ctx.writeAndFlush(fullResponse(exchange, Unpooled.EMPTY_BUFFER, body.sizeBytes))
        } else {
            when (body) {
                is ResponseBody.Bytes ->
                    ctx.writeAndFlush(fullResponse(exchange, Unpooled.wrappedBuffer(body.bytes), body.sizeBytes))
                is ResponseBody.FileBody -> writeFile(ctx, exchange, body)
                is ResponseBody.Chunks -> writeChunks(ctx, exchange, body)
            }
        }
        if (!exchange.keepAlive) {
            lastWrite.addListener(ChannelFutureListener.CLOSE)
        }
    }

    private fun fullResponse(exchange: Exchange, content: ByteBuf, sizeBytes: Long): FullHttpResponse =
        DefaultFullHttpResponse(HttpVersion.HTTP_1_1, nettyStatus(exchange), content).also {
            fillHeaders(it, exchange, sizeBytes.takeIf { size -> size != ResponseBody.UNKNOWN_SIZE })
        }

    /**
     * Streams a live body (ADR 0048). Each chunk's write is *awaited* before
     * the next is pulled from the flow — the socket's pace becomes the
     * producer's pace (backpressure with no buffer bookkeeping). A client
     * disconnect fails the pending write, which cancels this collection —
     * and structured concurrency carries that cancellation into the
     * producer's `flow { }` block.
     */
    private suspend fun writeChunks(
        ctx: ChannelHandlerContext,
        exchange: Exchange,
        body: ResponseBody.Chunks,
    ): ChannelFuture {
        val nettyResponse = DefaultHttpResponse(HttpVersion.HTTP_1_1, nettyStatus(exchange))
        fillHeaders(nettyResponse, exchange, contentLength = null) // chunked, length unknown
        ctx.writeAndFlush(nettyResponse).awaitWrite()
        body.chunks.collect { chunk ->
            ctx.writeAndFlush(DefaultHttpContent(Unpooled.wrappedBuffer(chunk))).awaitWrite()
        }
        return ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT)
    }

    private fun writeFile(ctx: ChannelHandlerContext, exchange: Exchange, body: ResponseBody.FileBody): ChannelFuture {
        val nettyResponse = DefaultHttpResponse(HttpVersion.HTTP_1_1, nettyStatus(exchange))
        fillHeaders(nettyResponse, exchange, body.sizeBytes)
        ctx.write(nettyResponse)
        return if (zeroCopy) {
            // sendfile: the kernel moves bytes disk→socket, userspace never sees them.
            ctx.write(DefaultFileRegion(body.path.toFile(), 0, body.sizeBytes))
            ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT)
        } else {
            // TLS/h2 must transform the bytes, so they go through as chunks;
            // HttpChunkedInput emits LastHttpContent itself when done.
            ctx.writeAndFlush(HttpChunkedInput(ChunkedNioFile(body.path.toFile())))
        }
    }

    private fun nettyStatus(exchange: Exchange): HttpResponseStatus =
        // The single point where framework status becomes wire status (ADR 0021);
        // valueOf supplies standard reason phrases for known codes.
        HttpResponseStatus.valueOf(exchange.response.status.code)

    private fun fillHeaders(nettyResponse: HttpResponse, exchange: Exchange, contentLength: Long?) {
        val response = exchange.response
        // Component headers first; the framework-owned ones after, so they win.
        for (name in response.headers.names()) {
            nettyResponse.headers().set(name, response.headers.getAll(name))
        }
        // One Set-Cookie line each — they must never be comma-joined (ADR 0041).
        for (cookie in response.cookies) {
            nettyResponse.headers().add(
                HttpHeaderNames.SET_COOKIE,
                ServerCookieEncoder.STRICT.encode(cookie.toNetty()),
            )
        }
        nettyResponse.headers()[HttpHeaderNames.CONTENT_TYPE] = response.contentType
        nettyResponse.headers()[REQUEST_ID_HEADER] = exchange.correlationId
        nettyResponse.headers()[HttpHeaderNames.DATE] = DateFormatter.format(Date()) // RFC 9110 SHOULD
        if (contentLength != null) {
            HttpUtil.setContentLength(nettyResponse, contentLength)
        } else {
            HttpUtil.setTransferEncodingChunked(nettyResponse, true) // streaming: length unknown
        }
        HttpUtil.setKeepAlive(nettyResponse, exchange.keepAlive)
    }

    /**
     * Suspends until Netty finishes this write; failure (client gone, channel
     * closed) surfaces as an exception — which is what turns a disconnect
     * into flow cancellation upstream.
     */
    private suspend fun ChannelFuture.awaitWrite(): Unit = suspendCancellableCoroutine { cont ->
        addListener { future ->
            if (future.isSuccess) {
                cont.resume(Unit) { _, _, _ -> }
            } else {
                cont.resumeWithException(future.cause() ?: IllegalStateException("write failed"))
            }
        }
    }

    private fun ResponseCookie.toNetty(): Cookie {
        val cookie = DefaultCookie(name, value)
        if (maxAgeSeconds != null) cookie.setMaxAge(maxAgeSeconds)
        cookie.setPath(path)
        if (domain != null) cookie.setDomain(domain)
        cookie.isHttpOnly = httpOnly
        cookie.isSecure = secure
        cookie.setSameSite(
            when (sameSite) {
                ResponseCookie.SameSite.STRICT -> CookieHeaderNames.SameSite.Strict
                ResponseCookie.SameSite.LAX -> CookieHeaderNames.SameSite.Lax
                ResponseCookie.SameSite.NONE -> CookieHeaderNames.SameSite.None
            },
        )
        return cookie
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
        // Decode/IO failure on the wire: no sensible response possible, drop the connection.
        logger.warn("Closing {} after transport error", ctx.channel(), cause)
        ctx.close()
    }

    companion object {
        const val REQUEST_ID_HEADER = "X-Request-Id"
        const val MDC_REQUEST_ID_KEY = "requestId"
        private val logger = LoggerFactory.getLogger(HttpRequestHandler::class.java)
    }
}
