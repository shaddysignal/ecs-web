package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.utils.TransportProvider
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelOption
import io.netty.handler.logging.LogLevel
import io.netty.handler.logging.LoggingHandler
import java.net.InetSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.slf4j.LoggerFactory

/**
 * Netty HTTP server executing every request through [pipeline].
 *
 * Owns the request-processing [CoroutineScope] (ADR 0013): SupervisorJob so
 * one failed request never cancels its siblings, Dispatchers.Default so
 * pipeline work never occupies an event-loop thread.
 *
 * [start] blocks until [close] is called (from another thread, a shutdown
 * hook, or `use`). The framework installs no shutdown hook itself — that's
 * the application's call.
 */
class HttpServer(pipeline: SystemPipeline) : AutoCloseable {

    private val processor = RequestProcessor(pipeline)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transport = TransportProvider.produce()
    private val parentGroup = transport.newParentGroup()
    private val childGroup = transport.newChildGroup()

    @Volatile
    private var serverChannel: Channel? = null

    /** The actually bound port once [start] has bound — pass 0 to get an ephemeral one. */
    @Volatile
    var port: Int? = null
        private set

    fun start(requestedPort: Int) {
        try {
            val bootstrap = ServerBootstrap()
                .group(parentGroup, childGroup)
                .channelFactory(transport::newServerChannel)
                .option(ChannelOption.SO_BACKLOG, SOCKET_BACKLOG)
                // Wire-level event log; DEBUG so production INFO stays quiet.
                .handler(LoggingHandler(LogLevel.DEBUG))
                .childOption(ChannelOption.SO_KEEPALIVE, true)
                .childHandler(HttpChannelInitializer(scope, processor))

            val channel = bootstrap.bind(requestedPort).sync().channel()
            serverChannel = channel
            val boundPort = (channel.localAddress() as InetSocketAddress).port
            port = boundPort
            logger.info("Listening on port {} ({} transport)", boundPort, transport::class.simpleName)

            channel.closeFuture().sync()
        } finally {
            close()
        }
    }

    override fun close() {
        scope.cancel()
        serverChannel?.close()
        childGroup.shutdownGracefully()
        parentGroup.shutdownGracefully()
    }

    companion object {
        private const val SOCKET_BACKLOG = 128
        private val logger = LoggerFactory.getLogger(HttpServer::class.java)
    }
}
