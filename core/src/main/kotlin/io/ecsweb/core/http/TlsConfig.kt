package io.ecsweb.core.http

import java.nio.file.Path

/**
 * TLS material for [HttpServer] (ADR 0026): a PEM certificate chain and a
 * PKCS#8 PEM private key — the format every ACME/Let's Encrypt tooling
 * emits. Framework-own type: no Netty SSL classes in the public API
 * (ADR 0021's boundary rule).
 */
data class TlsConfig(
    val certificateChain: Path,
    val privateKey: Path,
    /**
     * Offer HTTP/2 via ALPN (ADR 0030); clients that don't speak it fall back
     * to HTTP/1.1 in the same handshake. h2 is TLS-only here — browsers never
     * use cleartext h2c, so this flag lives on the TLS config.
     */
    val http2: Boolean = true,
)
