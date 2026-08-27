package io.ecsweb.core.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs blocking work (JDBC, file IO, legacy clients) on the elastic IO pool
 * (audit P3): the pipeline's Default pool is CPU-sized, and a blocked thread
 * there starves every request on the machine (ADR 0029's rule, packaged).
 */
suspend fun <T> blockingIo(block: () -> T): T = withContext(Dispatchers.IO) { block() }
