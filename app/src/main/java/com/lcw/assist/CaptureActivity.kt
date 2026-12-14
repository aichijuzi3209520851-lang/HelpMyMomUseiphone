package com.lcw.assist

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.lcw.assist.net.Proto
import com.lcw.assist.service.CaptureService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Session
import com.lcw.assist.util.AppLog

/**
 * 透明的授权跳板。
 * 拉起系统投屏授权窗，拿到结果后把令牌交给 CaptureService。
 */
class CaptureActivity : Activity() {

    private var launched = false
    private var consentSid = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consentSid = savedInstanceState?.getLong("sid") ?: intent.getLongExtra("sid", 0)
        launched = savedInstanceState?.getBoolean(KEY_LAUNCHED) == true
        if (launched) return
        launched = true
        start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (launched) return
        setIntent(intent)
        consentSid = intent.getLongExtra("sid", 0)
        start()
    }

    private fun start() {
        if (consentSid == 0L || consentSid != AssistLink.sid) { finish(); return }
        var ok = true
        when (intent?.action) {
            ACTION_ACCEPT -> AssistLink.accept(intent.getBooleanExtra("control", false))
            ACTION_RESUME -> ok = AssistLink.tryResume()
        }
        // 请求已超时、被取消或对方不在线时，不再弹系统授权窗
        if (!ok || AssistLink.session.value != Session.ACCEPTED) {
            if (!ok) Toast.makeText(this, "请等对方重新发起协助", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        launchConsent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LAUNCHED, launched)
        outState.putLong("sid", consentSid)
    }

    private fun launchConsent() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        // API 34+：把授权窗预设为"整个屏幕"，对方只需要点一次"开始"
        val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        try {
            startActivityForResult(i, REQ)
        } catch (e: Exception) {
            AppLog.e("capture", "无法拉起投屏授权", e)
            AssistLink.captureEnded(Proto.R_ERROR)
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ) return
        if (!AssistLink.canUseConsent(consentSid)) { finish(); return }
        if (resultCode == RESULT_OK && data != null) {
            runCatching { CaptureService.start(this, resultCode, data, consentSid) }
                .onSuccess {
                    if (AssistLink.control.value) startActivity(Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                .onFailure { AssistLink.endSession(Proto.R_SERVICE) }
        } else {
            AssistLink.captureEnded(Proto.R_DENIED)
        }
        finish()
    }

    companion object {
        const val ACTION_ACCEPT = "com.lcw.assist.action.ACCEPT"
        const val ACTION_RESUME = "com.lcw.assist.action.RESUME"
        private const val REQ = 2001
        private const val KEY_LAUNCHED = "launched"
    }
}
