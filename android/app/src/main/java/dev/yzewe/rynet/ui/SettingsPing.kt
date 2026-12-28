@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.yzewe.rynet.ui

import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.PingMode
import dev.yzewe.rynet.data.Settings
import kotlin.math.abs

private fun healthLabel(res: android.content.res.Resources, sec: Int): String = if (sec < 60) res.getString(R.string.settings_health_sec, sec) else res.getString(R.string.settings_health_min, sec / 60)

private fun List<Int>.nearest(value: Int): Int = minBy { abs(it - value) }

@Composable
internal fun HealthGroup(settings: Settings, onChange: (Settings) -> Unit) {
    val res = LocalResources.current
    Header(stringResource(R.string.settings_health))
    Group(
        listOf(
            Item(
                Glyph.Heart,
                stringResource(R.string.settings_health_check),
                stringResource(R.string.settings_health_check_summary),
                settings.healthCheck
            ) { onChange(settings.copy(healthCheck = !settings.healthCheck)) }
        )
    )
    Reveal(settings.healthCheck) {
        StepBlock(
            stringResource(R.string.settings_health_interval),
            Settings.HEALTH_STEPS,
            Settings.HEALTH_STEPS.nearest(settings.healthSec),
            { healthLabel(res, it) },
            tick = { if (it < 60) res.getString(R.string.settings_health_tick_sec, it) else res.getString(R.string.settings_health_tick_min, it / 60) }
        ) { onChange(settings.copy(healthSec = it)) }
        ChoiceBlock(
            stringResource(R.string.settings_health_on_lost),
            listOf(0, 1, 2),
            if (settings.healthIdle) {
                2
            } else if (settings.autoSwitch) {
                1
            } else {
                0
            },
            {
                when (it) {
                    1 -> res.getString(R.string.settings_health_switch)
                    2 -> res.getString(R.string.settings_health_notify_only)
                    else -> res.getString(R.string.settings_health_reconnect)
                }
            },
            { if (settings.autoSelect) res.getString(R.string.settings_health_auto) else "" },
            enabled = !settings.autoSelect
        ) { onChange(settings.copy(autoSwitch = it == 1, healthIdle = it == 2)) }
        if (!settings.healthIdle || settings.autoSelect) {
            Group(
                listOf(
                    Item(
                        Glyph.Bell,
                        stringResource(R.string.settings_health_notify),
                        stringResource(R.string.settings_health_notify_summary),
                        settings.healthNotify
                    ) { onChange(settings.copy(healthNotify = !settings.healthNotify)) }
                )
            )
        }
    }
}

private val PARALLEL = listOf(2, 4, 6, 8, 12, 16, 24, 32)

private val TIMEOUTS = listOf(2, 3, 4, 5, 6, 8, 10, 12)

@Composable
internal fun PingGroup(settings: Settings, onChange: (Settings) -> Unit) {
    val res = LocalResources.current
    var url by rememberKept("pingUrl")
    var ip by rememberKept("ipUrl")
    ip?.let { text ->
        IpUrlDialog(text, { ip = it }, onDismiss = { ip = null }) {
            onChange(settings.copy(ipUrl = it))
            ip = null
        }
    }
    url?.let { text ->
        PingUrlDialog(text, { url = it }, onDismiss = { url = null }) {
            onChange(settings.copy(pingUrl = it))
            url = null
        }
    }
    Group(
        items = listOf(
            Item(
                Glyph.Bolt,
                stringResource(R.string.settings_ping_on_start),
                stringResource(R.string.settings_ping_on_start_summary),
                settings.pingOnStart
            ) { onChange(settings.copy(pingOnStart = !settings.pingOnStart)) },
            Item(
                Glyph.Ping,
                stringResource(R.string.settings_ping_url),
                settings.pingUrl.ifBlank { stringResource(R.string.settings_ping_url_default) }
            ) { url = settings.pingUrl }
        ),
        top = {
            DropdownRow(
                Glyph.Speed,
                stringResource(R.string.settings_ping_method),
                PingMode.entries,
                settings.pingMode,
                { res.getString(it.title) }
            ) { onChange(settings.copy(pingMode = it)) }
        }
    )
    Header(stringResource(R.string.settings_ping_country))
    Group(
        listOf(
            Item(
                Glyph.Flag,
                stringResource(R.string.settings_servers_exit_flag),
                stringResource(R.string.settings_servers_exit_flag_summary),
                settings.exitFlags
            ) { onChange(settings.copy(exitFlags = !settings.exitFlags)) },
            Item(
                Glyph.IpCheck,
                stringResource(R.string.settings_ping_ip_url),
                settings.ipUrl.ifBlank { stringResource(R.string.settings_ping_ip_url_default) }
            ) { ip = settings.ipUrl }
        )
    )
    StepBlock(
        stringResource(R.string.settings_ping_parallel),
        PARALLEL,
        PARALLEL.nearest(settings.pingParallel),
        { "$it" }
    ) { onChange(settings.copy(pingParallel = it)) }
    StepBlock(
        stringResource(R.string.settings_ping_timeout),
        TIMEOUTS,
        TIMEOUTS.nearest(settings.pingTimeout),
        { res.getString(R.string.settings_health_sec, it) },
        tick = { "$it" }
    ) { onChange(settings.copy(pingTimeout = it)) }
}
