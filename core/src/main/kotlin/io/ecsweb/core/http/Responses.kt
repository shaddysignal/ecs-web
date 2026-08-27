package io.ecsweb.core.http

/** A redirect response (audit P5) — 302 by default, 301/303/307/308 via [status]. */
fun redirect(location: String, status: HttpStatus = HttpStatus.FOUND): HttpResponseComponent =
    HttpResponseComponent(status = status, headers = HttpHeaders.of("Location" to location))

/** An HTML response. Escape interpolated request data — see `htmlEscape` (ADR 0036). */
fun htmlResponse(body: String, status: HttpStatus = HttpStatus.OK): HttpResponseComponent =
    HttpResponseComponent(status, "text/html; charset=utf-8", body)
