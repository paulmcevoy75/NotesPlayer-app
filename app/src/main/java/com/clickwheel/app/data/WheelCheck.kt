package com.clickwheel.app.data

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Wheel Check (Settings › Interface & About): finds out what makes the screen stall.
 *
 * While it runs, a background thread keeps asking the screen's thread to do a tiny job. Whenever that job waits
 * longer than [STALL_MS], it looks at what the screen's thread is busy with and counts it. The report lists the
 * stalls and the busiest places in NotesPlayer's code, so the cause can be fixed.
 */
object WheelCheck {
    private const val STALL_MS = 50L

    @Volatile var running = false
        private set
    private val busy = ConcurrentHashMap<String, Int>()
    private var startedAt = 0L
    private var stalls = 0
    private var stalledMs = 0L
    private var worstMs = 0L
    private var checks = 0

    /** Counted by the app while a check runs (how often the library and the menus are rebuilt). */
    val libraryBuilds = AtomicInteger(0)
    val menuBuilds = AtomicInteger(0)
    val libraryBuildMs = AtomicLong(0)

    fun start() {
        if (running) return
        busy.clear(); stalls = 0; stalledMs = 0; worstMs = 0; checks = 0
        libraryBuilds.set(0); menuBuilds.set(0); libraryBuildMs.set(0)
        startedAt = SystemClock.uptimeMillis()
        running = true
        val main = Handler(Looper.getMainLooper())
        val mainThread = Looper.getMainLooper().thread
        Thread({
            while (running) {
                val done = AtomicLong(0)
                val asked = SystemClock.uptimeMillis()
                main.post { done.set(SystemClock.uptimeMillis()) }
                var sampled = false
                while (done.get() == 0L && running) {
                    Thread.sleep(10)
                    val waited = SystemClock.uptimeMillis() - asked
                    // still waiting: see what the screen's thread is doing (every 10 ms while it's stuck)
                    if (waited > STALL_MS) {
                        busy.merge(where(mainThread.stackTrace), 1, Int::plus)
                        sampled = true
                    }
                    if (waited > 10_000) break
                }
                val took = (done.get().takeIf { it > 0 } ?: SystemClock.uptimeMillis()) - asked
                checks++
                if (took > STALL_MS || sampled) { stalls++; stalledMs += took; if (took > worstMs) worstMs = took }
                Thread.sleep(16)
            }
        }, "WheelCheck").apply { isDaemon = true }.start()
    }

    fun stop(): String {
        running = false
        val secs = (SystemClock.uptimeMillis() - startedAt) / 1000.0
        val sb = StringBuilder()
        sb.append("NotesPlayer Wheel Check\n")
        sb.append("%.0f s · %d stalls over %d ms · %d ms stalled in all (%.0f%% of the time) · worst %d ms\n".format(
            secs, stalls, STALL_MS, stalledMs, if (secs > 0) stalledMs / 10.0 / secs else 0.0, worstMs))
        sb.append("library rebuilt ${libraryBuilds.get()}× (${libraryBuildMs.get()} ms) · menus rebuilt ${menuBuilds.get()}×\n\n")
        sb.append("Where the screen's thread was busy (samples, most first):\n")
        busy.entries.sortedByDescending { it.value }.take(12).forEach { (k, v) -> sb.append("\n[$v]\n").append(k).append('\n') }
        return sb.toString()
    }

    /** The interesting part of a stack: NotesPlayer's own frames, plus the frame it was in. */
    private fun where(st: Array<StackTraceElement>): String {
        val ours = st.filter { it.className.startsWith("com.clickwheel") }.take(6)
        val top = st.take(3)
        return (top.map { "  · $it" } + listOf("  —") + ours.map { "  $it" }).joinToString("\n")
    }
}
