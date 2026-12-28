package dev.yzewe.rynet.data

import android.content.Context
import android.os.Debug
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object Profiling {
    fun exportDir(ctx: Context) = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun stamp(): String = Instant.now().toString().take(19).replace(':', '-')

    fun clean(ctx: Context) {
        exportDir(ctx).listFiles()?.filter { it.name.endsWith(".hprof") || it.name.endsWith(".trace") }?.forEach { it.delete() }
    }

    fun dumpHeap(file: File) {
        val tmp = File(file.path + ".part")
        runCatching {
            Debug.dumpHprofData(tmp.path)
            tmp.renameTo(file)
        }.onFailure { tmp.delete() }
    }

    private fun marker(ctx: Context) = File(ctx.filesDir, "tools")

    fun shown(ctx: Context): Boolean = marker(ctx).exists()

    fun show(ctx: Context) {
        runCatching { marker(ctx).createNewFile() }
    }

    private val _tracing = MutableStateFlow<File?>(null)
    val tracing: StateFlow<File?> = _tracing

    private var finished: File? = null

    fun startTrace(ctx: Context): File {
        val f = File(exportDir(ctx), "rynet-ui-${stamp()}.trace")
        Debug.startMethodTracingSampling(f.path, 64 shl 20, 1000)
        finished = null
        _tracing.value = f
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (_tracing.value == f) stop(f) }, TRACE_MAX_MS)
        return f
    }

    private const val TRACE_MAX_MS = 60_000L

    private fun stop(f: File) {
        Debug.stopMethodTracing()
        finished = f
        _tracing.value = null
    }

    fun stopTrace(): File? {
        _tracing.value?.let(::stop)
        return finished
    }
}
