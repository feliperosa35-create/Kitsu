package com.example.procam

import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/** Shutdown can race a late camera callback, even after checking isShutdown. */
internal fun ExecutorService.trySubmit(job: () -> Unit): Boolean = try {
    execute(job)
    true
} catch (e: RejectedExecutionException) {
    if (!isShutdown) throw e
    false
}

/** An accepted YUV conversion may finish on ioExec just after procExec stopped
 * accepting jobs. Finish that already captured image on the calling worker. */
internal fun MainActivity.processCaptured(job: () -> Unit): Boolean {
    if (procExec.trySubmit(job)) return true
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
    job()
    return true
}
