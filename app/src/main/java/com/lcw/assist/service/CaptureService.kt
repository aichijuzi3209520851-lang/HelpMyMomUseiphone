package com.lcw.assist.service

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import com.lcw.assist.App
import com.lcw.assist.MainActivity
import com.lcw.assist.R
import com.lcw.assist.net.Proto
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Meta
import com.lcw.assist.session.RtcSession
import com.lcw.assist.session.Session
import com.lcw.assist.session.legacyVideoProfile
import com.lcw.assist.ui.InkOverlayView
import com.lcw.assist.util.AppLog
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 被协助端出帧服务：MediaProjection 抓屏 -> JPEG -> 中转；
 * 同时在屏幕上叠加标注层。
 *
 * 像素格式用 RGBA_8888 + Bitmap.compress(JPEG)：
 * 最初按计划走 ImageReader 的 YUV_420_888 直接压 JPEG，但在 Android 17 模拟器上
 * image.planes 会让进程原生崩溃（ImageReader.nativeCreatePlanes -> NewDirectByteBuffer），
 * 而且这种崩溃捕获不到、也没法在真机上验证，所以统一改成这一条经过实测的路径。
 */
class CaptureService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var projection: MediaProjection? = null
    private var callback: MediaProjection.Callback? = null
    @Volatile private var rtc: RtcSession? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var overlay: InkOverlayView? = null
    private var endBtn: View? = null
    private var scope: CoroutineScope? = null
    private var bitmap: Bitmap? = null
    private var compactPixels: ByteArray? = null
    private val encodeBuffer = ByteArrayOutputStream()
    private var cachedJpeg: ByteArray? = null
    private var capturedAt = 0L
    private var viewport = 0

    @Volatile private var stopping = false
    @Volatile private var videoOpen = false
    @Volatile private var tier = AssistLink.quality.value
    @Volatile private var sent = 0L
    @Volatile private var skipped = 0L
    private var curW = 0
    private var curH = 0
    private var lastOrientation = 0
    private var lastSend = 0L
    private var lastHash = 0
    private val crc = CRC32()
    private val crcChunk = ByteArray(16 * 1024)
    private val retryLatest = object : Runnable {
        override fun run() {
            val bytes = cachedJpeg ?: return
            if (stopping) return
            if (videoOpen && AssistLink.sendFrame(bytes, capturedAt)) {
                sent++
                lastSend = SystemClock.elapsedRealtime()
            } else worker?.postDelayed(this, 80)
        }
    }
    private var encMs = 0L
    private var encN = 0
    private var guardAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            overlay?.tick()
            // 权限与锁屏检查各要一次 Binder 调用，50ms 一次太密。降到每秒一次：
            // 系统主动停止投屏仍由 MediaProjection.Callback.onStop 立即覆盖。
            val now = SystemClock.elapsedRealtime()
            if (now - guardAt >= 1000L) {
                guardAt = now
                if (!Settings.canDrawOverlays(this@CaptureService)) { stopCapture(Proto.R_PERMISSION); return }
                // 系统在锁屏时会自动停止投屏并回调 onStop；这里再加一道保险，
                // 个别 ROM 不回调时也能及时收尾并给出"继续"入口
                if (!stopping && screenGone()) {
                    stopCapture(Proto.R_LOCKED)
                    return
                }
            }
            // 标注淡出在 10Hz 更新足够平滑，同时把常驻主线程开销减半。
            main.postDelayed(this, 100)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AssistLink.setup(this)
        instance = java.lang.ref.WeakReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_STOP) {
            stopCapture(Proto.R_USER)
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        // 只有在"已同意"状态下才允许开始抓屏（请求可能已经超时或被取消）
        if (!AssistLink.canUseConsent(intent?.getLongExtra("sid", 0) ?: 0)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = intent?.let { androidx.core.content.IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (code == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try { goForeground(); startProjection(code, data) }
        catch (e: Exception) { AppLog.e("capture", "投屏启动失败", e); stopCapture(Proto.R_SERVICE) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCapture(Proto.R_USER)
        instance.clear()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == lastOrientation || stopping) return
        lastOrientation = newConfig.orientation
        if (Build.VERSION.SDK_INT < 34) {
            val (w, h) = realSize()
            worker?.post { if (!stopping && !createDisplay(w, h)) main.post { stopCapture(Proto.R_ROTATED) } }
        }
    }

    // ------------------------------------------------------------------ 启动

    private fun goForeground() {
        val pi = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(
            this, 21, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), pi
        )
        val end = PendingIntent.getBroadcast(
            this, 22, Intent(this, ActionReceiver::class.java).setAction(AssistLinkService.ACT_END)
                .setData(("assist://capture/end/${AssistLink.sid}").toUri())
                .putExtra("sid", AssistLink.sid), pi
        )
        val n = NotificationCompat.Builder(this, App.CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_assist)
            .setContentTitle("正在被对方协助")
            .setContentText("点击屏幕边缘的红色按钮，立即结束共享和操作。")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "结束协助", end)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF, n)
        }
    }

    private fun startProjection(code: Int, data: Intent) {
        val mp = try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        } catch (e: Exception) {
            AppLog.e("capture", "获取投屏令牌失败", e)
            null
        }
        if (mp == null) {
            stopCapture(Proto.R_ERROR)
            return
        }
        projection = mp
        val cb = object : MediaProjection.Callback() {
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width <= 0 || height <= 0 || stopping) return
                worker?.post { if (!stopping && !createDisplay(width, height)) main.post { stopCapture(Proto.R_ROTATED) } }
            }
            override fun onStop() {
                val gone = screenGone()
                AppLog.i("capture", "投屏被系统停止 screenGone=$gone")
                stopCapture(if (gone) Proto.R_LOCKED else Proto.R_SYSTEM)
            }
        }
        callback = cb
        mp.registerCallback(cb, main)

        thread = HandlerThread("assist-capture").also { it.start() }
        worker = Handler(thread!!.looper)
        try { addOverlay() } catch (e: Exception) { stopCapture(Proto.R_PERMISSION); return }
        lastOrientation = resources.configuration.orientation
        val (initialW, initialH) = realSize()
        worker?.post {
            // 首次创建 RtcSession 会串行做 dlopen、EGL 和编解码器枚举，放在主线程就是点下"开始"后的一次长冻结。
            // 与 createDisplay 排在同一个工作线程上，顺序有保证。
            if (!stopping) {
                rtc = runCatching { AssistLink.prepareRtc() }
                    .getOrElse { AppLog.e("capture", "视频引擎初始化失败", it); main.post { stopCapture(Proto.R_ERROR) }; null }
            }
            if (!createDisplay(initialW, initialH)) main.post { stopCapture(Proto.R_ERROR) }
            else main.post {
                if (!stopping) {
                    if (rtc != null) onVideoOpen() else AssistLink.openVideoSender { onVideoOpen() }
                }
            }
        }
        worker?.postDelayed(heartbeat, 2000)

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch { AssistLink.annotations.collect { state -> overlay?.show(state) } }
        s.launch {
            AssistLink.quality.collect { t ->
                if (t != tier) {
                    tier = t
                    worker?.post {
                        if (!createDisplay(sourceWidth, sourceHeight)) main.post { stopCapture(Proto.R_ERROR) }
                    }
                    AppLog.i("capture", "画质档位=$t")
                }
            }
        }
        s.launch {
            AssistLink.session.collect {
                // 会话结束时按真实原因收尾（对端离线、锁屏、对方结束……），日志和提示才对得上
                if (it == Session.IDLE) stopCapture(AssistLink.endedReason.value ?: Proto.R_USER)
            }
        }
        main.post(ticker)
    }

    private fun onVideoOpen() {
        videoOpen = true
        val (dw, dh) = realSize()
        AssistLink.captureStarted(Meta(curW, curH, dw, dh, viewport))
        AppLog.i("capture", "视频通道已打开 ${curW}x${curH}")
    }

    /** 屏幕已熄灭或已锁定：继续抓屏没有意义，协助只能中断。 */
    private fun screenGone(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return !pm.isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }

    // ------------------------------------------------------------------ 抓屏

    private var sourceWidth = 0
    private var sourceHeight = 0
    private fun createDisplay(dw: Int, dh: Int): Boolean {
        if (stopping) return false
        val mp = projection ?: return false
        sourceWidth = dw
        sourceHeight = dh
        val (w, h) = scaled(dw, dh, longEdgeOf(tier))
        if (curW == w && curH == h && display != null) return true
        var pendingReader: ImageReader? = null
        return try {
            val oldReader = reader
            rtc?.resize(w, h, tier)
            val r = if (rtc != null) null else ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            pendingReader = r
            val target = rtc?.surface ?: requireNotNull(r).surface
            r?.setOnImageAvailableListener({ ir -> onImage(ir) }, worker)
            if (display == null) {
                display = mp.createVirtualDisplay(
                    "assist", w, h, resources.displayMetrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, target, null, worker,
                )
            } else {
                display?.surface = null
                display?.resize(w, h, resources.displayMetrics.densityDpi)
                display?.surface = target
            }
            reader = r
            pendingReader = null
            oldReader?.setOnImageAvailableListener(null, null)
            oldReader?.close()
            cachedJpeg = null
            lastHash = 0
            viewport++
            curW = w
            curH = h
            val version = viewport
            main.post { if (!stopping) { AssistLink.updateMeta(Meta(w, h, dw, dh, version)); overlay?.show(AssistLink.annotations.value) } }
            true
        } catch (e: Exception) {
            pendingReader?.close()
            AppLog.e("capture", "创建虚拟显示失败", e)
            releaseDisplay()
            false
        }
    }

    private fun releaseDisplay() {
        runCatching { display?.release() }
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        display = null
        reader = null
        lastHash = 0
    }

    private val drainLatest = Runnable { reader?.let { onImage(it) } }

    private fun onImage(ir: ImageReader) {
        if (stopping || ir !== reader) return
        val wait = lastSend + 1000L / fpsOf(tier) - SystemClock.elapsedRealtime()
        worker?.removeCallbacks(drainLatest)
        if (wait > 0) {
            // 留在 ImageReader 中，到点取最新一帧，避免漏掉滑动结束时的静止画面。
            worker?.postDelayed(drainLatest, wait)
            return
        }
        // 虚拟显示重建时 ImageReader 可能已经被关闭。这里必须兜住异常：
        // 工作线程里的未捕获异常会直接带倒整个进程。
        val image = try {
            ir.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            if (stopping) return
            val acquiredAt = System.currentTimeMillis()
            val now = SystemClock.elapsedRealtime()
            if (ir !== reader) return
            val w = image.width
            val h = image.height
            val plane = image.planes[0]
            if (plane.pixelStride != 4) {
                AppLog.e("capture", "意外的像素格式 stride=${plane.pixelStride}")
                main.post { stopCapture(Proto.R_ERROR) }
                return
            }
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val rowBytes = w * 4
            if (buf.capacity() < (h - 1) * rowStride + rowBytes) {
                AppLog.e("capture", "缓冲区过小 cap=${buf.capacity()} 需要=${(h - 1) * rowStride + rowBytes}")
                main.post { stopCapture(Proto.R_ERROR) }
                return
            }
            val t0 = SystemClock.elapsedRealtime()
            val pixels = if (rowStride == rowBytes) {
                buf.position(0)
                buf.limit(rowBytes * h)
                buf
            } else {
                val compact = compactPixels?.takeIf { it.size == rowBytes * h }
                    ?: ByteArray(rowBytes * h).also { compactPixels = it }
                for (r in 0 until h) {
                    buf.position(r * rowStride)
                    buf.get(compact, r * rowBytes, rowBytes)
                }
                ByteBuffer.wrap(compact)
            }
            val hash = checksum(pixels)
            if (hash == lastHash && cachedJpeg != null) {
                skipped++
                return
            }
            pixels.rewind()
            var bmp = bitmap
            if (bmp == null || bmp.width != w || bmp.height != h) {
                bmp?.recycle()
                bmp = createBitmap(w, h)
                bitmap = bmp
            }
            bmp.copyPixelsFromBuffer(pixels)
            val jpeg = compress(bmp)
            encMs += SystemClock.elapsedRealtime() - t0
            encN++
            lastHash = hash
            lastSend = now
            cachedJpeg = jpeg
            capturedAt = acquiredAt
            worker?.removeCallbacks(retryLatest)
            if (AssistLink.sendFrame(jpeg, acquiredAt)) sent++ else {
                skipped++
                worker?.postDelayed(retryLatest, 80)
            }
        } catch (e: Exception) {
            AppLog.e("capture", "出帧失败", e)
        } finally {
            image.close()
        }
    }

    /** API 24/25 没有 CRC32.update(ByteBuffer)，分块读取后走所有版本都有的数组重载。 */
    private fun checksum(buffer: ByteBuffer): Int {
        crc.reset()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            crc.update(buffer)
        } else {
            val duplicate = buffer.duplicate()
            while (duplicate.hasRemaining()) {
                val count = minOf(duplicate.remaining(), crcChunk.size)
                duplicate.get(crcChunk, 0, count)
                crc.update(crcChunk, 0, count)
            }
        }
        return crc.value.toInt()
    }

    private fun compress(bmp: Bitmap): ByteArray {
        encodeBuffer.reset()
        bmp.compress(Bitmap.CompressFormat.JPEG, qualityOf(tier), encodeBuffer)
        return encodeBuffer.toByteArray()
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (stopping) return
            if (rtc != null) {
                rtc?.refresh()
                main.post { if (!stopping && AssistLink.control.value) AssistLink.sendMeta() }
            }
            val bytes = cachedJpeg
            val now = SystemClock.elapsedRealtime()
            if (bytes != null && videoOpen && now - lastSend >= 2000) {
                if (AssistLink.sendFrame(bytes, capturedAt)) sent++ else skipped++
                lastSend = now
            }
            worker?.postDelayed(this, 1000)
        }
    }

    private fun fpsOf(t: String) = legacyVideoProfile(t).fps

    private fun qualityOf(t: String) = legacyVideoProfile(t).jpegQuality

    private fun longEdgeOf(t: String) = legacyVideoProfile(t).longEdge

    private fun realSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun scaled(dw: Int, dh: Int, longEdge: Int): Pair<Int, Int> {
        val k = longEdge.toFloat() / max(dw, dh)
        val w = ((dw * k).roundToInt() / 2) * 2
        val h = ((dh * k).roundToInt() / 2) * 2
        return max(w, 2) to max(h, 2)
    }

    // ------------------------------------------------------------------ 标注层

    private fun addOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            AppLog.i("overlay", "没有悬浮窗权限，标注层不显示")
            return
        }
        val wm = getSystemService(WindowManager::class.java)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        val v = InkOverlayView(this)
        v.show(AssistLink.annotations.value)
        lp.alpha = if (Build.VERSION.SDK_INT >= 31) minOf(0.75f, getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch) else 0.75f
        wm.addView(v, lp)
        overlay = v

        // 结束按钮：贴在右边缘、略高于中线，尽量不挡内容
        val size = (48 * resources.displayMetrics.density).toInt()
        val btn = TextView(this).apply {
            text = "结束"
            contentDescription = "结束协助"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xEBB42318.toInt())
            }
            setOnClickListener { stopCapture(Proto.R_USER) }
        }
        val blp = WindowManager.LayoutParams(
            size, size, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = (6 * resources.displayMetrics.density).toInt()
            y = -(60 * resources.displayMetrics.density).toInt()
        }
        wm.addView(btn, blp)
        endBtn = btn
    }

    private fun removeOverlay() {
        val wm = getSystemService(WindowManager::class.java)
        overlay?.let { runCatching { wm.removeView(it) } }
        endBtn?.let { runCatching { wm.removeView(it) } }
        overlay = null
        endBtn = null
    }

    // ------------------------------------------------------------------ 停止

    private fun stopCapture(reason: String) {
        if (stopping) return
        stopping = true
        AppLog.i(
            "capture",
            "停止：$reason 已发=$sent 跳过=$skipped 编码平均=${if (encN > 0) encMs / encN else 0}ms",
        )
        main.removeCallbacks(ticker)
        scope?.cancel()
        scope = null
        removeOverlay()
        val captureWorker = worker
        captureWorker?.removeCallbacks(heartbeat)
        captureWorker?.post { releaseDisplay(); bitmap?.recycle(); bitmap = null; cachedJpeg = null; compactPixels = null }
        callback?.let { runCatching { projection?.unregisterCallback(it) } }
        callback = null
        runCatching { projection?.stop() }
        projection = null
        thread?.quitSafely()
        thread = null
        worker = null
        videoOpen = false
        AssistLink.captureEnded(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private var instance = java.lang.ref.WeakReference<CaptureService>(null)
        val active: Boolean get() = instance.get()?.let { it.projection != null && !it.stopping } == true
        fun stopNow(reason: String) { instance.get()?.stopCapture(reason) }

        const val ACT_STOP = "com.lcw.assist.action.STOP_CAPTURE"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val NOTIF = 1004

        fun start(ctx: Context, code: Int, data: Intent, sid: Long) {
            val i = Intent(ctx, CaptureService::class.java)
                .putExtra("sid", sid)
                .putExtra(EXTRA_CODE, code)
                .putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(ctx, i)
        }
    }
}
