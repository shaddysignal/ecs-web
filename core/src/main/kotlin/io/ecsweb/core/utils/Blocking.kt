package io.ecsweb.core.utils

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs blocking work (JDBC, file IO, legacy clients) on the elastic IO pool
 * (audit P3): the pipeline's Default pool is CPU-sized, and a blocked thread
 * there starves every request on the machine (ADR 0029's rule, packaged).
 * [dispatcher] is a parameter so tests can run the block inline.
 */
suspend fun <T> blockingIo(dispatcher: CoroutineDispatcher = Dispatchers.IO, block: () -> T): T =
    withContext(dispatcher) { block() }
