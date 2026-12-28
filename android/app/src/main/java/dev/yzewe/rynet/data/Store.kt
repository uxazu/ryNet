package dev.yzewe.rynet.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.json.JSONObject

object Store {
    private fun file(ctx: Context, name: String) = File(ctx.filesDir, name)

    fun read(ctx: Context, name: String): String? = file(ctx, name).takeIf { it.exists() }?.text()

    class Cached<T : Any>(private val name: String, private val parse: (String) -> T?) {
        @Volatile private var last: Pair<String, T>? = null

        fun load(ctx: Context): T? {
            val text = read(ctx, name) ?: return null
            return last?.takeIf { it.first == text }?.second ?: parse(text)?.also { last = text to it }
        }
    }

    fun json(ctx: Context, name: String): JSONObject? = jsonOrNull(read(ctx, name))

    fun write(ctx: Context, name: String, text: String): Boolean = try {
        file(ctx, name).replaceText(text)
        true
    } catch (e: IOException) {
        false
    }

    private val busy = Any()
    private var held = false

    fun <T> alone(ctx: Context, block: () -> T): T = synchronized(busy) {
        if (held) return block()
        val file = try {
            RandomAccessFile(file(ctx, "write.lock"), "rw")
        } catch (e: IOException) {
            null
        }
        file.use {
            runCatching { file?.channel?.lock() }
            held = true
            try {
                block()
            } finally {
                held = false
            }
        }
    }

    fun delete(ctx: Context, name: String) {
        file(ctx, name).delete()
    }

    const val SUB_BODY = "sub.json"
    const val SUB_META = "sub_meta.json"
    const val SELECTED = "selected.txt"
    const val STATE = "state.json"
}
