package io.ecsweb.core.utils

import io.netty.channel.EventLoopGroup
import io.netty.channel.IoHandlerFactory
import io.netty.channel.MultiThreadIoEventLoopGroup
import io.netty.channel.ServerChannel
import io.netty.channel.epoll.Epoll
import io.netty.channel.epoll.EpollIoHandler
import io.netty.channel.epoll.EpollServerSocketChannel
import io.netty.channel.kqueue.KQueue
import io.netty.channel.kqueue.KQueueIoHandler
import io.netty.channel.kqueue.KQueueServerSocketChannel
import io.netty.channel.nio.NioIoHandler
import io.netty.channel.socket.nio.NioServerSocketChannel

/**
 * The socket transport in use: a row of data, not a type per platform — the
 * three transports differ only in which IO handler and server channel they
 * construct.
 */
internal class Transport private constructor(
    val name: String,
    private val ioHandler: () -> IoHandlerFactory,
    val newServerChannel: () -> ServerChannel,
) {
    /** [threads] = 0 lets Netty size the group (2 × cores). */
    fun newGroup(threads: Int = 0): EventLoopGroup = MultiThreadIoEventLoopGroup(threads, ioHandler())

    companion object {
        /** Native transport when its library loads, NIO otherwise. */
        val best: Transport by lazy {
            when {
                usable { Epoll.isAvailable() } ->
                    Transport("epoll", { EpollIoHandler.newFactory() }, ::EpollServerSocketChannel)
                usable { KQueue.isAvailable() } ->
                    Transport("kqueue", { KQueueIoHandler.newFactory() }, ::KQueueServerSocketChannel)
                else -> Transport("nio", { NioIoHandler.newFactory() }, ::NioServerSocketChannel)
            }
        }

        // Catching Throwable is deliberate: a missing native lib surfaces as
        // NoClassDefFoundError/UnsatisfiedLinkError, and "not available" is the answer.
        @Suppress("TooGenericExceptionCaught", "SwallowedException")
        private fun usable(probe: () -> Boolean): Boolean = try {
            probe()
        } catch (_: Throwable) {
            false
        }
    }
}
