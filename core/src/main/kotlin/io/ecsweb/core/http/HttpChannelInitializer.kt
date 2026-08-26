package io.ecsweb.core.http

import io.netty.channel.ChannelInitializer
import io.netty.channel.socket.SocketChannel
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpServerCodec
import kotlinx.coroutines.CoroutineScope

internal class HttpChannelInitializer(
    private val scope: CoroutineScope,
    private val processor: RequestProcessor,
) : ChannelInitializer<SocketChannel>() {

    override fun initChannel(socketChannel: SocketChannel) {
        val pipeline = socketChannel.pipeline()
        pipeline.addLast("httpServerCodec", HttpServerCodec())
        pipeline.addLast("httpAggregator", HttpObjectAggregator(MAX_CONTENT_LENGTH_BYTES))
        pipeline.addLast("httpHandler", HttpRequestHandler(scope, processor))
    }

    companion object {
        /** Requests with bodies above this are rejected by the aggregator with 413. */
        private const val MAX_CONTENT_LENGTH_BYTES = 512 * 1024
    }
}
