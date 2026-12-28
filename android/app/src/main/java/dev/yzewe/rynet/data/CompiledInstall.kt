package dev.yzewe.rynet.data

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.res.AssetManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.profileinstaller.DeviceProfileWriter
import androidx.profileinstaller.ProfileInstaller
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object CompiledInstall {
    private const val PROFILE = "dexopt/baseline.prof"
    private const val META = "dexopt/baseline.profm"

    fun start(ctx: Context, apk: File, onFail: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val profile = File(apk.parentFile, "base.dm")
        if (!pack(ctx, apk, profile)) return false
        commit(ctx, mapOf("base.apk" to apk, "base.dm" to profile), onFail)
        return true
    }

    private fun assets(ctx: Context, apk: File): AssetManager? {
        val app = ctx.packageManager.getPackageArchiveInfo(apk.path, 0)?.applicationInfo ?: return null
        app.sourceDir = apk.path
        app.publicSourceDir = apk.path
        return ctx.packageManager.getResourcesForApplication(app).assets
    }

    @SuppressLint("RestrictedApi")
    fun pack(ctx: Context, apk: File, out: File): Boolean {
        val assets = assets(ctx, apk) ?: return false
        val raw = File(out.parentFile, "primary.prof").apply { delete() }
        val silent = object : ProfileInstaller.DiagnosticsCallback {
            override fun onDiagnosticReceived(code: Int, data: Any?) {}
            override fun onResultReceived(code: Int, data: Any?) {}
        }
        try {
            val writer = DeviceProfileWriter(assets, Runnable::run, silent, "base.apk", PROFILE, META, raw)
            if (!writer.deviceAllowsProfileInstallerAotWrites() || !writer.read().transcodeIfNeeded().write()) return false
            ZipOutputStream(out.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("primary.prof"))
                raw.inputStream().use { it.copyTo(zip) }
                zip.putNextEntry(ZipEntry("primary.profm"))
                assets.open(META).use { it.copyTo(zip) }
            }
            return true
        } finally {
            raw.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun commit(ctx: Context, files: Map<String, File>, onFail: () -> Unit) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(files.values.sumOf { it.length() })
        val id = installer.createSession(params)
        val action = "${ctx.packageName}.INSTALL_$id"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val asked = status == PackageInstaller.STATUS_PENDING_USER_ACTION && runCatching {
                    ctx.startActivity(IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (asked) return
                runCatching { ctx.unregisterReceiver(this) }
                runCatching { installer.abandonSession(id) }
                if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) onFail()
            }
        }
        try {
            installer.openSession(id).use { session ->
                for ((name, file) in files) session.openWrite(name, 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                ContextCompat.registerReceiver(ctx, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(ctx, id, Intent(action).setPackage(ctx.packageName), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { ctx.unregisterReceiver(receiver) }
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}
