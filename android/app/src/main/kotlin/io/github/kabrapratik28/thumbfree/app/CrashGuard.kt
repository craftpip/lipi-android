package io.github.kabrapratik28.thumbfree.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Keeps the main process alive through a bug. The bubble's accessibility service lives in this process, and when a
 * service dies a few times in a row Android stops restarting it until the owner turns it off and on in Settings: one
 * uncaught exception left the bubble gone for good. So an exception on the main thread is caught and the main loop goes
 * on, and one on another thread ends only that thread. Errors (out of memory, a broken stack) still end the process.
 *
 * Each catch is logged and kept in `filesDir/crashes.txt` (the last [KEEP] lines) with the exception's class and where
 * it was thrown, never its message, which can carry the text of a take.
 */
object CrashGuard {
    private const val TAG = "ThumbFree"
    private const val KEEP = 200
    private var file: File? = null

    fun install(filesDir: File) {
        file = File(filesDir, "crashes.txt")
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            if (e !is Exception || thread == Looper.getMainLooper().thread) system?.uncaughtException(thread, e)
            else record("thread ${thread.name}", e) // only this thread ends
        }
        // Runs the main loop inside a catch: Looper.loop() returns only by throwing, and the next loop picks up the
        // queue where it was.
        Handler(Looper.getMainLooper()).post {
            while (true) {
                try {
                    Looper.loop()
                } catch (e: Exception) {
                    record("main", e)
                }
            }
        }
    }

    /** The exception's class and its first frames: where, never what (a message can carry text). */
    fun describe(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.take(3).toList()
        return chain.joinToString(" <- ") { t ->
            t.javaClass.name + " at " + t.stackTrace.take(6).joinToString(" | ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        }
    }

    private fun record(where: String, e: Exception) {
        val line = "${System.currentTimeMillis()} $where ${describe(e)}"
        Log.e(TAG, "crash_caught $line")
        runCatching {
            val f = file ?: return
            val lines = (if (f.exists()) f.readLines() else emptyList()) + line
            f.writeText(lines.takeLast(KEEP).joinToString("\n", postfix = "\n"))
        }
    }
}
