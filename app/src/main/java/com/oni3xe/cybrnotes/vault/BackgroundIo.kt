package com.oni3xe.cybrnotes.vault

import android.os.Handler
import android.os.Looper
import com.oni3xe.cybrnotes.data.IoQueue
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * One background thread for every vault read and write (notes, boards, rescans), so work runs in
 * the order it was asked for and never on the main thread; callbacks come back on the main thread.
 */
class BackgroundIo : IoQueue {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "vault-io").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** The same thread as a coroutine dispatcher (rescans, migration). */
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    override fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        executor.execute {
            val result = runCatching(work)
            main.post { done(result) }
        }
    }
}
