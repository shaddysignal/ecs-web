package io.ecsweb.core.http

import io.netty.channel.Channel
import io.netty.channel.ChannelDuplexHandler
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelPipeline
import io.netty.channel.socket.SocketChannel
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.codec.http2.Http2FrameCodecBuilder
import io.netty.handler.codec.http2.Http2MultiplexHandler
import io.netty.handler.codec.http2.Http2StreamFrameToHttpObjectCodec
import io.netty.handler.ssl.ApplicationProtocolNames
import io.netty.handler.ssl.ApplicationProtocolNegotiationHandler
import io.netty.handler.ssl.SslContext
import io.netty.handler.stream.ChunkedWriteHandler
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import org.slf4j.LoggerFactory

internal class HttpChannelInitializer(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
    private val sslContext: SslContext? = null,
    private val http2: Boolean = false,
    private val idleTimeout: Duration = Duration.ZERO,
    private val maxRequestBytes: Int = HttpServer.DEFAULT_MAX_REQUEST_BYTES,
) : ChannelInitializer<SocketChannel>() {

    override fun initChannel(socketChannel: SocketChannel) {
        val pipeline = socketChannel.pipeline()
        if (idleTimeout.isPositive()) {
            // First, on the connection: covers the TLS handshake and header
            // dribbling too — the slowloris defense (ADR 0043).
            pipeline.addLast(
                "idle",
                IdleStateHandler(0, 0, idleTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS),
            )
            pipeline.addLast("idleCloser", IdleConnectionCloser())
        }
        if (sslContext != null) {
            // TLS decrypts/encrypts everything after it, so it must precede the codecs.
            pipeline.addLast("ssl", sslContext.newHandler(socketChannel.alloc()))
            if (http2) {
                // Protocol picked per-connection by ALPN during the handshake.
                pipeline.addLast("alpn", HttpProtocolNegotiationHandler(scope, processor, maxRequestBytes))
                return
            }
        }
        // Plaintext HTTP/1.1 is the only path where sendfile zero-copy is legal
        // (no handler needs to transform the bytes) — ADR 0031.
        addHttp1Handlers(pipeline, scope, processor, maxRequestBytes, zeroCopy = true)
    }

    companion object {
        fun addHttp1Handlers(
            pipeline: ChannelPipeline,
            scope: CoroutineScope,
            processor: RequestProcessor,
            maxRequestBytes: Int,
            zeroCopy: Boolean = false,
        ) {
            pipeline.addLast("httpServerCodec", HttpServerCodec())
            pipeline.addLast("httpAggregator", HttpObjectAggregator(maxRequestBytes))
            pipeline.addLast("chunkedWriter", ChunkedWriteHandler())
            pipeline.addLast("httpHandler", HttpRequestHandler(scope, processor, zeroCopy))
        }

        fun addHttp2StreamHandlers(
            pipeline: ChannelPipeline,
            scope: CoroutineScope,
            processor: RequestProcessor,
            maxRequestBytes: Int,
        ) {
            // Translates each h2 stream into HTTP/1-style objects, so the
            // aggregator + handler stack is reused verbatim (ADR 0030).
            pipeline.addLast("h2ToHttp", Http2StreamFrameToHttpObjectCodec(true))
            pipeline.addLast("httpAggregator", HttpObjectAggregator(maxRequestBytes))
            pipeline.addLast("chunkedWriter", ChunkedWriteHandler())
            pipeline.addLast("httpHandler", HttpRequestHandler(scope, processor, zeroCopy = false))
        }
    }
}

/** Closes connections the IdleStateHandler flagged (ADR 0043). */
internal class IdleConnectionCloser : ChannelDuplexHandler() {
    override fun userEventTriggered(ctx: ChannelHandlerContext, evt: Any) {
        if (evt is IdleStateEvent) {
            logger.debug("Closing idle connection {}", ctx.channel())
            ctx.close()
        } else {
            super.userEventTriggered(ctx, evt)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(IdleConnectionCloser::class.java)
    }
}

/**
 * Configures the connection once ALPN has settled: h2 gets the multiplexed
 * frame codec (each stream becomes a child channel running the ordinary HTTP
 * stack); anything else falls back to plain HTTP/1.1 (ADR 0030).
 */
internal class HttpProtocolNegotiationHandler(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
    private val maxRequestBytes: Int,
) : ApplicationProtocolNegotiationHandler(ApplicationProtocolNames.HTTP_1_1) {

    override fun configurePipeline(ctx: ChannelHandlerContext, protocol: String) {
        when (protocol) {
            ApplicationProtocolNames.HTTP_2 -> ctx.pipeline().addLast(
                Http2FrameCodecBuilder.forServer().build(),
                Http2MultiplexHandler(Http2StreamInitializer(scope, processor, maxRequestBytes)),
            )
            else -> HttpChannelInitializer.addHttp1Handlers(ctx.pipeline(), scope, processor, maxRequestBytes)
        }
    }
}

private class Http2StreamInitializer(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
    private val maxRequestBytes: Int,
) : ChannelInitializer<Channel>() {

    override fun initChannel(ch: Channel) {
        HttpChannelInitializer.addHttp2StreamHandlers(ch.pipeline(), scope, processor, maxRequestBytes)
    }
}
