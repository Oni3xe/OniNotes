package com.oni3xe.cybrnotes.data

/**
 * Where store work runs. The app passes a background queue (one IO thread, results back on the
 * main thread, in order); JVM tests use [Direct], which runs the work and the callback at once.
 */
interface IoQueue {
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit)

    object Direct : IoQueue {
        override fun <T> run(work: () -> T, done: (Result<T>) -> Unit) = done(runCatching(work))
    }
}
