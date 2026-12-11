package com.lcw.assist

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 第二期（代点击 / 滑动 / 打字）才会真正用到。
 * 第一期只在"权限体检"里展示它是否开启，不做任何操作。
 */
class AssistAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        Logx.i("a11y", "无障碍服务已连接")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
