package dev.yzewe.rynet.vpn

import android.os.SystemClock
import dev.yzewe.rynet.data.Diag
import dev.yzewe.rynet.data.Local
import dev.yzewe.rynet.data.Selection
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.vpn.RynetService.Companion.underlying
import dev.yzewe.rynet.vpn.RynetService.Live

private const val RENEW_WAIT_MS = 12_000L
private const val RENEW_GAP_MS = 30 * 60_000L
private const val RENEW_FRESH_MS = 5 * 60_000L

internal fun renewDue(updatedAt: Long, triedAt: Long, now: Long): Boolean =
    now - updatedAt !in 0 until RENEW_FRESH_MS && now - triedAt !in 0 until RENEW_GAP_MS

internal fun moved(was: String?, now: String?): Boolean = was != null && now != null && was != now

internal fun RynetService.renew(sel: Selection, gen: Int): Boolean {
    if (!Settings.load(this).subRenew || underlying() == null) return false
    val sub = Subs.list(this).firstOrNull { it.id == sel.sub && !Local.isLocal(it) } ?: return false
    val now = System.currentTimeMillis()
    if (!renewDue(sub.info.updatedAt, renewed[sub.id] ?: 0L, now)) return false
    val was = Subs.linkOf(this, sel)
    if (!once(refreshing, "rynet-subs") { refreshSub(sub, now, direct = true) }) return false
    renewed[sub.id] = now
    val until = SystemClock.elapsedRealtime() + RENEW_WAIT_MS
    while (refreshing.get() && gen == generation && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
    return gen == generation && Subs.linkOf(this, sel) != was
}

internal fun RynetService.follow(l: Live, gen: Int): Boolean {
    val sel = Selection(l.sub, l.profile)
    val settings = Settings.load(this)
    if (!settings.subRenew || gen != generation || live !== l || !moved(l.link, Subs.linkOf(this, sel)) || !answers(l, settings)) return false
    Diag.event(this, "vpn", "state" to "new_settings", "profile" to l.profile)
    main.post { if (gen == generation && live === l) connect(sel) }
    return true
}
