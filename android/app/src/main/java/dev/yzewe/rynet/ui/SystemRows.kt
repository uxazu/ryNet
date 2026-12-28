package dev.yzewe.rynet.ui

import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.AppIcon
import dev.yzewe.rynet.data.Settings as AppSettings
import dev.yzewe.rynet.vpn.QuickTile

private const val VPN_OFF_WIFI = 1

private const val VPN_OFF_LOCK = 2

@Composable
internal fun PowerGroup(settings: AppSettings, onChange: (AppSettings) -> Unit) {
    val pauseWifi = stringResource(R.string.settings_app_pause_wifi)
    val offScreen = stringResource(R.string.settings_app_off_screen)
    val system = systemPower()
    Header(stringResource(R.string.settings_power))
    Group(
        top = {
            DropdownChecks(
                Glyph.TimerOff,
                stringResource(R.string.settings_app_vpn_off),
                listOf(VPN_OFF_WIFI, VPN_OFF_LOCK),
                setOfNotNull(VPN_OFF_WIFI.takeIf { settings.wifiPause }, VPN_OFF_LOCK.takeIf { settings.lockOff }),
                { if (it == VPN_OFF_WIFI) pauseWifi else offScreen },
                none = stringResource(R.string.settings_app_never)
            ) { o, on -> onChange(if (o == VPN_OFF_WIFI) settings.copy(wifiPause = on) else settings.copy(lockOff = on)) }
        },
        items = listOf(
            Item(Glyph.Power, stringResource(R.string.settings_app_autostart), stringResource(R.string.settings_app_autostart_summary), settings.autostart) { onChange(settings.copy(autostart = !settings.autostart)) },
            Item(Glyph.Awake, stringResource(R.string.settings_app_background), stringResource(R.string.settings_app_background_summary), settings.background) { onChange(settings.copy(background = !settings.background)) }
        ) + system
    )
}

@Composable
private fun systemPower(): List<Item> {
    val ctx = LocalContext.current
    var unrestricted by remember { mutableStateOf(ctx.batteryUnrestricted()) }
    LifecycleResumeEffect(Unit) {
        unrestricted = ctx.batteryUnrestricted()
        onPauseOrDispose {}
    }
    val battery = remember(unrestricted) { ctx.firstOpenable(ctx.batteryIntents(unrestricted)) }
    val alwaysOn = remember { ctx.firstOpenable(listOf(Intent(Settings.ACTION_VPN_SETTINGS))) }
    return listOfNotNull(
        battery?.let { Item(Glyph.Battery, stringResource(R.string.settings_system_battery), stringResource(if (unrestricted) R.string.settings_system_battery_free else R.string.settings_system_battery_limited)) { ctx.open(it) } },
        alwaysOn?.let { Item(Glyph.Lock, stringResource(R.string.settings_system_always_on), stringResource(R.string.settings_system_always_on_summary)) { ctx.open(it) } }
    )
}

@Composable
internal fun SystemGroup() {
    val ctx = LocalContext.current
    var tileAdded by remember { mutableStateOf(QuickTile.added(ctx)) }
    LifecycleResumeEffect(Unit) {
        tileAdded = QuickTile.added(ctx)
        onPauseOrDispose {}
    }
    if (Build.VERSION.SDK_INT < 33 || tileAdded || isTv(ctx)) return
    Header(stringResource(R.string.settings_system))
    Group(
        listOf(
            Item(Glyph.Grid, stringResource(R.string.settings_system_tile), stringResource(R.string.settings_system_tile_summary), action = true) {
                ctx.requestTile { tileAdded = true }
            }
        )
    )
}

@Composable
internal fun ToolsGroup(settings: AppSettings, onChange: (AppSettings) -> Unit) {
    val ctx = LocalContext.current
    Header(stringResource(R.string.settings_tools))
    Group(
        listOfNotNull(
            Item(Glyph.Extension, stringResource(R.string.plugins_title), stringResource(R.string.plugins_entry_summary)) { ctx.startActivity(SettingsActivity.plugins(ctx)) },
            Item(Glyph.Remote, stringResource(R.string.settings_app_remote), stringResource(R.string.settings_app_remote_summary), settings.remoteControl) { onChange(settings.copy(remoteControl = !settings.remoteControl)) },
            Item(Glyph.Bug, stringResource(R.string.settings_diag), stringResource(R.string.settings_diag_summary)) { ctx.startActivity(SettingsActivity.diag(ctx)) }.takeIf { !isWide() }
        )
    )
}

private fun Context.batteryUnrestricted(): Boolean = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

@SuppressLint("BatteryLife")
private fun Context.batteryIntents(unrestricted: Boolean): List<Intent> = listOfNotNull(
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")).takeIf { !unrestricted && !resources.getBoolean(R.bool.play) },
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
)

private fun Context.firstOpenable(intents: List<Intent>): Intent? = intents.firstOrNull { it.resolveActivity(packageManager) != null }

private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent) }
}

@RequiresApi(33)
private fun Context.requestTile(onAdded: () -> Unit) {
    runCatching {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, dev.yzewe.rvpn.vpn.QuickTile::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, AppIcon.notif(this)),
            mainExecutor
        ) { if (it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) onAdded() }
    }
}
