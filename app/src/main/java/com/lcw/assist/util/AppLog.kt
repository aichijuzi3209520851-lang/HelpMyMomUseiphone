package com.lcw.assist.util

import android.content.Context
import android.content.Intent
import android.util.Log
import com.lcw.assist.App
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地滚动日志（最多 400 行）。
 * 出问题时在对方手机上"导出日志"，文本会分享到微信/文件管理器。
 */
object AppLog {
    private const val FILE = "assist.log"
    private const val MAX = 400
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private val writer = java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.ArrayBlockingQueue(256), { task -> Thread(task, "assist-log").apply { isDaemon = true } },
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
    private var cachedLines: java.util.ArrayDeque<String>? = null
    private var pendingTrim = 0

    fun i(tag: String, msg: String) {
        Log.i("Assist", "[$tag] $msg")
        append("I", tag, msg)
    }

    fun e(tag: String, msg: String, t: Throwable? = null) {
        Log.e("Assist", "[$tag] $msg", t)
        append("E", tag, msg + (t?.let { " | " + it.javaClass.simpleName + ": " + it.message } ?: ""))
    }

    private fun append(level: String, tag: String, msg: String) {
        writer.execute {
            try {
                val f = File(App.app.filesDir, FILE)
                val lines = cachedLines ?: java.util.ArrayDeque(if (f.exists()) f.readLines().takeLast(MAX) else emptyList()).also { cachedLines = it }
                val line = "${fmt.format(Date())} $level $tag $msg".take(2048)
                lines.addLast(line)
                var trimmed = 0
                while (lines.size > MAX) { lines.removeFirst(); trimmed++ }
                // 平时只追加一行；只有被挤掉的行攒够一定数量才整体重写一次，避免每条日志都重写整个文件。
                if (trimmed == 0) f.appendText(line + "\n")
                else if (pendingTrim >= 40) { f.writeText(lines.joinToString("\n")); pendingTrim = 0 }
                else pendingTrim += trimmed
            } catch (e: Exception) {
                // 日志失败不影响主流程
            }
        }
    }

    fun read(): String = try {
        File(App.app.filesDir, FILE).readText()
    } catch (e: Exception) {
        ""
    }

    fun share(context: Context) {
        writer.execute {
        val text = diagnostics(context) + "\n" + read()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "远程协助日志")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            context.startActivity(Intent.createChooser(intent, "导出日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        }
    }
}
