package com.tvremote.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Tiny threading helper: background work and posting back to the main thread. */
object Bg {
    private val pool = Executors.newCachedThreadPool()
    val main = Handler(Looper.getMainLooper())

    fun io(block: () -> Unit) {
        pool.execute(block)
    }

    fun ui(block: () -> Unit) {
        main.post(block)
    }
}
