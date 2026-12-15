package com.lcw.assist.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Path
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Meta
import org.json.JSONObject

class AssistAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            AssistLink.revokeControl()
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 界面换了就立刻重新校验，别让缓存跨过窗口变化
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) windowAt = 0L
    }
    override fun onInterrupt() = finishDrag()

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var stroke: GestureDescription.StrokeDescription? = null
    private var x = 0f
    private var y = 0f
    private var busy = false
    private var target: Pair<Float, Float>? = null
    private var ending = false
    private val release = Runnable { finishDrag() }
    private var screenAt = 0L
    private var screenOk = false
    private var windowAt = 0L
    private var windowOk = false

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

    /**
     * 每次手势都取 rootInActiveWindow 再 findFocus，等于把整棵无障碍树走一遍；
     * 拖动时手势间隔 35ms，主线程根本扛不住。两项校验各自缓存 200ms，
     * 窗口切换时立即失效。200ms 覆盖约 6 次连续手势，密码框判断的滞后窗口也限制在这个量级。
     */
    private fun screenReady(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - screenAt < 200L) return screenOk
        screenAt = now
        screenOk = !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            getSystemService(PowerManager::class.java).isInteractive
        return screenOk
    }

    private fun windowAllowed(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - windowAt < 200L) return windowOk
        windowAt = now
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        windowOk = root != null && pkg != null && pkg != "android" && pkg != packageName &&
            !blocked.containsMatchIn(pkg) &&
            root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.isPassword != true
        return windowOk
    }

    internal fun perform(o: JSONObject, m: Meta) {
        if (!screenReady()) return
        if (o.optString("action") == "home") {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        if (!windowAllowed()) return
        when (o.optString("action")) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "dragStart", "dragMove", "dragEnd" -> {
                // 代操作手势同时服务 WebRTC 和低延迟兼容通道；这里只受 Android 版本限制。
                if (android.os.Build.VERSION.SDK_INT < 26) return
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
