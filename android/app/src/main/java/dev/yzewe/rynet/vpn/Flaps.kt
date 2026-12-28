package dev.yzewe.rynet.vpn

import dev.yzewe.rynet.data.Selection

internal class Flaps {
    private var answered: Pair<Selection, Long>? = null
    private val failed = HashMap<Selection, Long>()

    @Synchronized
    fun answered(s: Selection, now: Long) {
        answered = s to now
    }

    @Synchronized
    fun repeated(s: Selection, now: Long): Boolean = answered?.let { (was, at) -> was == s && now - at < AGAIN_MS } == true

    @Synchronized
    fun back() {
        answered = null
    }

    @Synchronized
    fun failed(s: Selection, now: Long) {
        answered = null
        failed[s] = now
    }

    @Synchronized
    fun avoid(now: Long): Set<Selection> {
        failed.values.removeAll { now - it >= AVOID_MS }
        return failed.keys.toSet()
    }

    @Synchronized
    fun clear() {
        answered = null
        failed.clear()
    }

    companion object {
        const val AGAIN_MS = 10 * 60_000L
        const val AVOID_MS = 30 * 60_000L
    }
}
