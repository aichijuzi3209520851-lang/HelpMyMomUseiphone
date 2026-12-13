package com.lcw.assist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Path
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

class AssistAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            Link.revokeControl()
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = finishDrag()

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var stroke: GestureDescription.StrokeDescription? = null
    private var x = 0f
    private var y = 0f
    private var busy = false
    private var target: Pair<Float, Float>? = null
    private var ending = false
    private val release = Runnable { finishDrag() }

    internal fun finishDrag() {
        handler.removeCallbacks(release)
        if (android.os.Build.VERSION.SDK_INT < 26 || stroke == null) return
        target = x to y
        ending = true
        advance()
    }

    // 系统同一时刻只允许一个手势。当前小段结束前只保留最新坐标。
    @androidx.annotation.RequiresApi(26)
    private fun advance() {
        if (busy) return
        val (toX, toY) = target ?: return
        target = null
        val path = Path().apply {
            moveTo(x, y)
            if (x != toX || y != toY) lineTo(toX, toY)
        }
        val step = stroke?.continueStroke(path, 0, 32, !ending)
            ?: GestureDescription.StrokeDescription(path, 0, 32, true)
        x = toX
        y = toY
        stroke = step
        busy = true
        val last = ending
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription) {
                if (stroke !== step) return
                busy = false
                if (last) stroke = null else advance()
            }
            override fun onCancelled(gestureDescription: GestureDescription) {
                if (stroke === step) { busy = false; stroke = null }
            }
        }
        if (!dispatchGesture(GestureDescription.Builder().addStroke(step).build(), callback, handler)) {
            busy = false
            stroke = null
        }
    }

    internal fun perform(o: JSONObject, m: Meta) {
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive) return
        if (o.optString("action") == "home") {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg == "android" || pkg == packageName || blocked.containsMatchIn(pkg) ||
            root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.isPassword == true) return
        when (o.optString("action")) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "dragStart", "dragMove", "dragEnd" -> {
                if (android.os.Build.VERSION.SDK_INT < 26 || Link.rtc.value == null) return
                val action = o.getString("action")
                val p = listOf("x", "y", "endX", "endY").map { o.optDouble(it).toFloat() }
                if (p.any { it !in 0f..1f }) return
                if (action == "dragStart") {
                    if (stroke != null) return
                    x = p[0] * (m.dw - 1)
                    y = p[1] * (m.dh - 1)
                } else if (stroke == null || ending) return
                handler.removeCallbacks(release)
                ending = action == "dragEnd"
                if (!ending) handler.postDelayed(release, 700)
                target = p[2] * (m.dw - 1) to p[3] * (m.dh - 1)
                advance()
            }
            "touch" -> {
                val p = listOf("x", "y", "endX", "endY").map { o.optDouble(it).toFloat() }
                if (p.any { it !in 0f..1f }) return
                val path = Path().apply {
                    moveTo(p[0] * (m.dw - 1), p[1] * (m.dh - 1))
                    if (p[0] != p[2] || p[1] != p[3]) lineTo(p[2] * (m.dw - 1), p[3] * (m.dh - 1))
                }
                val stroke = GestureDescription.StrokeDescription(path, 0, o.optLong("ms").coerceIn(50, 800))
                dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
            }
        }
    }

    companion object {
        private val blocked = Regex("settings|permissioncontroller|packageinstaller|systemui|securitycenter|bank|alipay|wallet|payment|authenticator", RegexOption.IGNORE_CASE)
        var current: AssistAccessibilityService? by androidx.compose.runtime.mutableStateOf(null)
            private set
    }
}
