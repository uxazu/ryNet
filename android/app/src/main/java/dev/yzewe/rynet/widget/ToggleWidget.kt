package dev.yzewe.rynet.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.AppIcon
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Status
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.data.VpnState
import dev.yzewe.rynet.ui.HomeActivity
import dev.yzewe.rynet.vpn.RynetService

open class ToggleWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        RynetService.settle(ctx)
        mgr.updateAppWidget(ids, views(ctx))
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) toggle(ctx) else super.onReceive(ctx, intent)
    }

    private fun toggle(ctx: Context) {
        RynetService.settle(ctx)
        val s = VpnState.load(ctx)
        if (s.status.active) {
            RynetService.disconnect(ctx, "widget")
            return
        }
        Subs.selection(ctx)?.let { RynetService.connect(ctx, it) }
    }

    companion object {
        private const val ACTION_TOGGLE = "dev.yzewe.rynet.WIDGET_TOGGLE"

        internal fun views(ctx: Context): RemoteViews {
            val s = VpnState.load(ctx)
            val on = s.status == Status.On
            val busy = s.status == Status.Connecting
            val v = RemoteViews(ctx.packageName, R.layout.widget_toggle)
            v.setInt(R.id.widget_root, "setBackgroundResource", if (on) R.drawable.widget_bg_on else R.drawable.widget_bg_off)
            v.setInt(R.id.widget_badge, "setBackgroundResource", if (on) R.drawable.widget_badge_on else R.drawable.widget_badge_off)
            v.setTextViewText(
                R.id.widget_title,
                ctx.getString(
                    when {
                        s.blocked -> R.string.notif_blocked
                        s.failing -> R.string.notif_server_down
                        on -> R.string.status_on
                        busy -> R.string.status_connecting
                        s.status == Status.Error -> R.string.status_error
                        else -> R.string.status_off
                    }
                )
            )
            val server = Profile.label((s.profile ?: Subs.selection(ctx)?.profile).orEmpty())
            v.setTextViewText(R.id.widget_subtitle, server)
            v.paint(ctx, R.id.widget_title, "setTextColor", if (on) R.color.widget_on_fg else R.color.widget_off_fg)
            v.paint(ctx, R.id.widget_subtitle, "setTextColor", if (on) R.color.widget_on_fg2 else R.color.widget_off_fg2)
            v.setImageViewResource(R.id.widget_icon, AppIcon.notif(ctx))
            v.paint(ctx, R.id.widget_icon, "setColorFilter", if (on) R.color.widget_badge_on_fg else R.color.widget_badge_off_fg)
            val needsApp = !on && !busy && (Subs.selection(ctx) == null || !Settings.load(ctx).proxyMode && !RynetService.allowed(ctx))
            val click = if (needsApp) {
                PendingIntent.getActivity(ctx, 0, Intent(ctx, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            } else {
                PendingIntent.getBroadcast(
                    ctx,
                    0,
                    Intent(ctx, dev.yzewe.rvpn.widget.ToggleWidget::class.java).setAction(ACTION_TOGGLE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            }
            v.setOnClickPendingIntent(R.id.widget_root, click)
            return v
        }

        private fun RemoteViews.paint(ctx: Context, view: Int, method: String, color: Int) =
            if (Build.VERSION.SDK_INT >= 31) setColor(view, method, color) else setInt(view, method, ctx.getColor(color))

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, dev.yzewe.rvpn.widget.ToggleWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
            runCatching { TileService.requestListeningState(ctx, ComponentName(ctx, dev.yzewe.rvpn.vpn.QuickTile::class.java)) }
        }
    }
}
