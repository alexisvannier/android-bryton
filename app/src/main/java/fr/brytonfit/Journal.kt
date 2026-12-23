package fr.brytonfit

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Recent events, shown on screen and in logcat. */
object Journal {
    private const val MAX = 200
    private val lines = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())

    /** Called on the main thread after each change. */
    @Volatile var onChange: (() -> Unit)? = null

    fun add(message: String) {
        Log.i("BrytonFit", message)
        synchronized(lines) {
            lines.addFirst("${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)}  $message")
            if (lines.size > MAX) lines.removeLast()
        }
        changed()
    }

    /** Refreshes the screen. */
    fun changed() {
        main.post { onChange?.invoke() }
    }

    fun text(): String = synchronized(lines) { lines.joinToString("\n") }
}
