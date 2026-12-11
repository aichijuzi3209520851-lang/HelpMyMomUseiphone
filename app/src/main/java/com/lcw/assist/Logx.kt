package com.lcw.assist

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地滚动日志（最多 400 行）。
 * 出问题时在对方手机上"导出日志"，文本会分享到微信/文件管理器。
 */
object Logx {
    private const val FILE = "assist.log"
    private const val MAX = 400
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val lock = Any()

    fun i(tag: String, msg: String) {
        Log.i("Assist", "[$tag] $msg")
        append("I", tag, msg)
    }

    fun e(tag: String, msg: String, t: Throwable? = null) {
        Log.e("Assist", "[$tag] $msg", t)
        append("E", tag, msg + (t?.let { " | " + it.javaClass.simpleName + ": " + it.message } ?: ""))
    }

    private fun append(level: String, tag: String, msg: String) {
        synchronized(lock) {
            try {
                val f = File(App.app.filesDir, FILE)
                val lines = if (f.exists()) f.readLines().toMutableList() else mutableListOf()
                lines += "${fmt.format(Date())} $level $tag $msg"
                while (lines.size > MAX) lines.removeAt(0)
                f.writeText(lines.joinToString("\n"))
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
        val text = read()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "远程协助日志")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "导出日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
