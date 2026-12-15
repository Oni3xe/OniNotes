package com.oni3xe.cybrnotes.vault

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * Runs independent file-system calls side by side. A SAF call is a binder round trip (a few ms each),
 * so a vault of hundreds of files is dominated by waiting, not by work; a handful of threads cuts that
 * by the same factor. Results keep the order of the input.
 */
internal object Parallel {
    fun <T, R> map(items: List<T>, threads: Int, work: (T) -> R): List<R> {
        if (threads <= 1 || items.size <= 1) return items.map(work)
        val pool = Executors.newFixedThreadPool(minOf(threads, items.size)) { r -> Thread(r, "vault-read").apply { isDaemon = true } }
        try {
            val futures = items.map { item -> pool.submit<R> { work(item) } }
            return futures.map {
                try {
                    it.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdown()
        }
    }
}
