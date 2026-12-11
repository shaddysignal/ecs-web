package io.ecsweb.core.http

import io.netty.channel.Channel
import io.netty.channel.ChannelDuplexHandler
import io.netty.channel.ChannelHandler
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
import kotlinx.coroutines.CoroutineScope
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * Builds each connection's handler chain: idle guard, TLS, then one request
 * stack — the same aggregator + writer + [HttpRequestHandler] for HTTP/1.1
 * and for every HTTP/2 stream; only the codec in front differs (ADR 0030).
 */
internal class HttpChannelInitializer(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
    private val sslContext: SslContext? = null,
    private val http2: Boolean = false,
    private val idleTimeout: Duration = Duration.ZERO,
    private val maxRequestBytes: Int = HttpServer.DEFAULT_MAX_REQUEST_BYTES,
) : ChannelInitializer<SocketChannel>() {

    private val h2Streams = object : ChannelInitializer<Channel>() {
        override fun initChannel(stream: Channel) {
            stream.pipeline().addRequestStack(Http2StreamFrameToHttpObjectCodec(true), zeroCopy = false)
        }
    }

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
        if (sslContext == null) {
            // Plaintext HTTP/1.1 is the only path where sendfile zero-copy is
            // legal: nothing downstream has to transform the bytes (ADR 0031).
            pipeline.addRequestStack(HttpServerCodec(), zeroCopy = true)
            return
        }
        // TLS decrypts/encrypts everything after it, so it must precede the codecs.
        pipeline.addLast("ssl", sslContext.newHandler(socketChannel.alloc()))
        if (http2) {
            pipeline.addLast("alpn", protocolNegotiator()) // protocol picked per connection
        } else {
            pipeline.addRequestStack(HttpServerCodec(), zeroCopy = false)
        }
    }

    private fun ChannelPipeline.addRequestStack(codec: ChannelHandler, zeroCopy: Boolean) {
        addLast("httpCodec", codec)
        addLast("httpAggregator", HttpObjectAggregator(maxRequestBytes))
        addLast("chunkedWriter", ChunkedWriteHandler())
        addLast("httpHandler", HttpRequestHandler(scope, processor, zeroCopy))
    }

    /**
     * Configures the connection once ALPN has settled: h2 gets the multiplexed
     * frame codec, whose every stream is a child channel running the ordinary
     * request stack behind a translating codec; anything else falls back to
     * HTTP/1.1 (ADR 0030).
     */
    private fun protocolNegotiator() =
        object : ApplicationProtocolNegotiationHandler(ApplicationProtocolNames.HTTP_1_1) {
            override fun configurePipeline(ctx: ChannelHandlerContext, protocol: String) {
                if (protocol == ApplicationProtocolNames.HTTP_2) {
                    ctx.pipeline()
                        .addLast(Http2FrameCodecBuilder.forServer().build(), Http2MultiplexHandler(h2Streams))
                } else {
                    ctx.pipeline().addRequestStack(HttpServerCodec(), zeroCopy = false)
                }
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
        val logger: Logger = LoggerFactory.getLogger(IdleConnectionCloser::class.java)
    }
}
