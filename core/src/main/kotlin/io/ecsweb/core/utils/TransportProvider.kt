package io.ecsweb.core.utils

import io.netty.channel.EventLoopGroup
import io.netty.channel.MultiThreadIoEventLoopGroup
import io.netty.channel.ServerChannel
import io.netty.channel.epoll.EpollIoHandler
import io.netty.channel.epoll.EpollServerSocketChannel
import io.netty.channel.kqueue.KQueueIoHandler
import io.netty.channel.kqueue.KQueueServerSocketChannel
import io.netty.channel.nio.NioIoHandler
import io.netty.channel.socket.nio.NioServerSocketChannel

internal sealed interface TransportProvider {
    val isAvailable: Boolean

    fun newParentGroup(): EventLoopGroup

    fun newChildGroup(): EventLoopGroup

    fun newServerChannel(): ServerChannel

    object Nio : TransportProvider {
        override val isAvailable get() = true

        override fun newParentGroup() = MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory())

        override fun newChildGroup() = MultiThreadIoEventLoopGroup(NioIoHandler.newFactory())

        override fun newServerChannel() = NioServerSocketChannel()
    }

    object Epoll : TransportProvider {
        // Catching Throwable is deliberate: a missing native lib surfaces as
        // NoClassDefFoundError/UnsatisfiedLinkError, and "not available" is the answer.
        @Suppress("TooGenericExceptionCaught", "SwallowedException")
        override val isAvailable get() = try {
            io.netty.channel.epoll.Epoll.isAvailable()
        } catch (_: Throwable) { false }

        override fun newParentGroup() = MultiThreadIoEventLoopGroup(1, EpollIoHandler.newFactory())

        override fun newChildGroup() = MultiThreadIoEventLoopGroup(EpollIoHandler.newFactory())

        override fun newServerChannel() = EpollServerSocketChannel()
    }

    object KQueue : TransportProvider {
        @Suppress("TooGenericExceptionCaught", "SwallowedException") // same rationale as Epoll
        override val isAvailable get() = try {
            io.netty.channel.kqueue.KQueue.isAvailable()
        } catch (_: Throwable) { false }

        override fun newParentGroup() = MultiThreadIoEventLoopGroup(1, KQueueIoHandler.newFactory())

        override fun newChildGroup() = MultiThreadIoEventLoopGroup(KQueueIoHandler.newFactory())

        override fun newServerChannel() = KQueueServerSocketChannel()
    }

    companion object {
        private val available by lazy {
            arrayOf(Epoll, KQueue, Nio).first { it.isAvailable }
        }

        fun produce(): TransportProvider = available
    }
}
