package io.ecsweb.core.http

import java.nio.file.Path
import kotlinx.coroutines.flow.Flow

/**
 * What a response carries (ADR 0031). Sealed: the transport `when`s over the
 * variants, and adding one (Chunks/SSE is the anticipated next) is a compile
 * error everywhere it isn't handled — exactly what we want for a wire-format
 * decision.
 */
sealed interface ResponseBody {

    val sizeBytes: Long

    class Bytes(val bytes: ByteArray) : ResponseBody {
        override val sizeBytes: Long get() = bytes.size.toLong()
    }

    /**
     * A file the *transport* streams — zero-copy [io.netty.channel.FileRegion]
     * on plaintext HTTP/1.1, chunked reads under TLS/h2. Systems never load
     * it into memory; [sizeBytes] is captured at stat time for Content-Length.
     */
    class FileBody(val path: Path, override val sizeBytes: Long) : ResponseBody

    /**
     * A live stream (ADR 0048): the transport collects the flow *after* the
     * pipeline finishes, writing and flushing each chunk (awaited writes =
     * backpressure), with `Transfer-Encoding: chunked` since the length is
     * unknown ([sizeBytes] = [UNKNOWN_SIZE]). Client disconnect cancels the
     * collection — and with it the producer flow. The request deadline
     * (ADR 0023) covers the pipeline only; the stream may outlive it.
     */
    class Chunks(val chunks: Flow<ByteArray>) : ResponseBody {
        override val sizeBytes: Long get() = UNKNOWN_SIZE
    }

    companion object {
        const val UNKNOWN_SIZE: Long = -1L
        val EMPTY: Bytes = Bytes(ByteArray(0))
    }
}
