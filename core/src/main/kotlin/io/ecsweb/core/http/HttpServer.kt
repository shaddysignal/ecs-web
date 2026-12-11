package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.utils.Transport
import io.ecsweb.core.utils.awaitChildren
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelFactory
import io.netty.channel.ChannelOption
import io.netty.handler.logging.LogLevel
import io.netty.handler.logging.LoggingHandler
import io.netty.handler.ssl.ApplicationProtocolConfig
import io.netty.handler.ssl.ApplicationProtocolNames
import io.netty.handler.ssl.SslContextBuilder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Netty HTTP server executing every request through [pipeline].
 *
 * Owns the request-processing [CoroutineScope] (ADR 0013): SupervisorJob so
 * one failed request never cancels its siblings; [dispatcher] defaults to
 * Dispatchers.Default so pipeline work never occupies an event-loop thread
 * (a parameter so tests can substitute their own).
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
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val processor = RequestProcessor(pipeline, requestTimeout)

    // Built eagerly so bad key material fails at construction, not first
    // connection. JDK TLS provider — see ADR 0026 for the BoringSSL trade-off.
    private val http2 = tls?.http2 == true
    private val sslContext = tls?.let { config ->
        val builder = SslContextBuilder.forServer(config.certificateChain.toFile(), config.privateKey.toFile())
        if (config.http2) {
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
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val transport = Transport.best
    private val parentGroup = transport.newGroup(threads = 1) // accepts only
    private val childGroup = transport.newGroup()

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
                .channelFactory(ChannelFactory { transport.newServerChannel() })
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
                transport.name,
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
        val inFlight = scope.coroutineContext.job.children.count()
        if (inFlight == 0) return

        logger.info("Draining {} in-flight request(s), up to {}", inFlight, drainTimeout)
        if (!awaitChildren(scope, drainTimeout)) {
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
