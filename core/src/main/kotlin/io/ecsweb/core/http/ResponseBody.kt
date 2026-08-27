package io.ecsweb.core.http

import java.nio.file.Path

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

    companion object {
        val EMPTY: Bytes = Bytes(ByteArray(0))
    }
}
