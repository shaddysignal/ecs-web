package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.utils.TransportProvider
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelOption
import io.netty.handler.logging.LogLevel
import io.netty.handler.logging.LoggingHandler
import io.netty.handler.ssl.ApplicationProtocolConfig
import io.netty.handler.ssl.ApplicationProtocolNames
import io.netty.handler.ssl.SslContextBuilder
import java.net.InetSocketAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

/**
 * Netty HTTP server executing every request through [pipeline].
 *
 * Owns the request-processing [CoroutineScope] (ADR 0013): SupervisorJob so
 * one failed request never cancels its siblings, Dispatchers.Default so
 * pipeline work never occupies an event-loop thread.
 *
 * [start] blocks until [close] is called (from another thread, a shutdown
 * hook, or `use`). [close] drains gracefully (ADR 0023): stop accepting,
 * give in-flight requests up to [drainTimeout] to finish, then cancel the
 * stragglers. The framework installs no shutdown hook itself — that's the
 * application's call.
 */
class HttpServer(
    pipeline: SystemPipeline,
    requestTimeout: Duration = RequestProcessor.DEFAULT_TIMEOUT,
    private val drainTimeout: Duration = DEFAULT_DRAIN_TIMEOUT,
    tls: TlsConfig? = null,
    /**
     * Connections idle (no reads *and* no writes) longer than this are
     * closed — the slowloris defense (ADR 0043). Zero disables.
     */
    private val idleTimeout: Duration = DEFAULT_IDLE_TIMEOUT,
    /** Request bodies above this are rejected with 413 by the aggregator. */
    private val maxRequestBytes: Int = DEFAULT_MAX_REQUEST_BYTES,
) : AutoCloseable {

    private val processor = RequestProcessor(pipeline, requestTimeout)

    // Built eagerly so bad key material fails at construction, not first
    // connection. JDK TLS provider — see ADR 0026 for the BoringSSL trade-off.
    private val http2 = tls?.http2 == true
    private val sslContext = tls?.let {
        val builder = SslContextBuilder.forServer(it.certificateChain.toFile(), it.privateKey.toFile())
        if (it.http2) {
            builder.applicationProtocolConfig(
                ApplicationProtocolConfig(
                    ApplicationProtocolConfig.Protocol.ALPN,
                    ApplicationProtocolConfig.SelectorFailureBehavior.NO_ADVERTISE,
                    ApplicationProtocolConfig.SelectedListenerFailureBehavior.ACCEPT,
                    ApplicationProtocolNames.HTTP_2,
                    ApplicationProtocolNames.HTTP_1_1,
                ),
            )
        }
        builder.build()
    }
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
                .childHandler(
                    HttpChannelInitializer(scope, processor, sslContext, http2, idleTimeout, maxRequestBytes),
                )

            val channel = bootstrap.bind(requestedPort).sync().channel()
            serverChannel = channel
            val boundPort = (channel.localAddress() as InetSocketAddress).port
            port = boundPort
            logger.info(
                "Listening on port {} ({} transport, {})",
                boundPort,
                transport::class.simpleName,
                if (sslContext != null) "https" else "http",
            )

            channel.closeFuture().sync()
        } finally {
            close()
        }
    }

    override fun close() {
        // Order matters (ADR 0023): stop accepting, drain, then tear down.
        serverChannel?.close()?.syncUninterruptibly()
        drainInFlight()
        scope.cancel()
        childGroup.shutdownGracefully()
        parentGroup.shutdownGracefully()
    }

    private fun drainInFlight() {
        // Every request coroutine is a child of the scope's SupervisorJob —
        // the supervision tree doubles as the in-flight request registry.
        val inFlight = scope.coroutineContext.job.children.toList()
        if (inFlight.isEmpty()) return

        logger.info("Draining {} in-flight request(s), up to {}", inFlight.size, drainTimeout)
        val drained = runBlocking {
            withTimeoutOrNull(drainTimeout) {
                inFlight.joinAll()
                true
            }
        } ?: false
        if (!drained) {
            logger.warn("Drain exceeded {}; cancelling remaining requests", drainTimeout)
        }
    }

    companion object {
        private const val SOCKET_BACKLOG = 128
        const val DEFAULT_MAX_REQUEST_BYTES: Int = 512 * 1024
        val DEFAULT_DRAIN_TIMEOUT: Duration = 15.seconds
        val DEFAULT_IDLE_TIMEOUT: Duration = 60.seconds
        private val logger = LoggerFactory.getLogger(HttpServer::class.java)
    }
}
