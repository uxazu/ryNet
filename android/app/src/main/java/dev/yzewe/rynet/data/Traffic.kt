package dev.yzewe.rynet.data

import org.json.JSONArray

data class Flow(val app: String, val host: String, val to: String, val bytes: Long, val count: Int, val ago: Int, val live: Boolean, val old: Boolean = false, val also: Set<String> = emptySet()) {
    val fresh: Boolean get() = live || ago < 60
    val key: String get() = "$app|$host"

    val piece: Piece?
        get() = when {
            host.isEmpty() -> Piece(Part.App, app)
            else -> Routes.guess(host.removePrefix("www."))
        }
}

object Traffic {
    fun parse(text: String): List<Flow> = runCatching { JSONArray(text) }.getOrNull().objects().map {
        Flow(it.optString("app"), it.optString("host"), it.optString("to"), it.optLong("bytes"), it.optInt("count"), it.optInt("ago"), it.optBoolean("live"), it.optBoolean("old"))
    }

    fun group(rows: List<Flow>, browsers: Set<String>): List<Flow> = rows
        .map { if (it.app.isNotEmpty() && it.app !in browsers && Routes.validPackage(it.app)) it.copy(host = "") else it.copy(host = it.host.removePrefix("www.")) }
        .groupBy { it.app to it.host }.values
        .map { all ->
            val now = all.filter { !it.old }
            val ways = now.ifEmpty { all }.groupBy { it.to }.mapValues { (_, x) -> x.sumOf { it.bytes } }
            val to = ways.maxBy { it.value }.key
            all[0].copy(to = to, bytes = all.sumOf { it.bytes }, count = all.sumOf { it.count }, ago = all.minOf { it.ago }, live = all.any { it.live }, old = now.isEmpty(), also = if (now.isEmpty()) emptySet() else ways.keys - to)
        }
        .sortedWith(compareBy<Flow> { !it.fresh }.thenByDescending { it.bytes })

    fun order(was: List<Flow>, now: List<Flow>, still: Boolean = false): List<Flow> {
        val place = was.withIndex().associate { (i, f) -> f.key to i }
        val out = now.sortedBy { place[it.key] ?: Int.MAX_VALUE }.toMutableList()
        if (still) return out
        for (i in 1 until out.size) {
            var at = i
            while (at > 0 && ahead(out[at], out[at - 1])) {
                out[at] = out[at - 1].also { out[at - 1] = out[at] }
                at--
            }
        }
        return out
    }

    private fun ahead(a: Flow, b: Flow): Boolean = if (a.fresh != b.fresh) a.fresh else a.bytes > b.bytes * LEAD

    fun climber(was: List<Flow>, now: List<Flow>): String? {
        val keys = now.mapTo(HashSet()) { it.key }
        val place = was.filter { it.key in keys }.withIndex().associate { (i, f) -> f.key to i }
        val moves = now.filter { it.key in place }.mapIndexed { i, f -> f.key to place.getValue(f.key) - i }
        val up = moves.maxByOrNull { it.second }?.takeIf { it.second > 0 } ?: return null
        return up.first.takeIf { up.second >= -moves.minOf { it.second } }
    }

    private const val LEAD = 1.2
}
