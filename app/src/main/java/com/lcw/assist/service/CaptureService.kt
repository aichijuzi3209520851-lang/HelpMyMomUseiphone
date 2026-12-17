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
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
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
import com.lcw.assist.session.videoProfile
import com.lcw.assist.session.videoSize
import com.lcw.assist.ui.InkOverlayView
import com.lcw.assist.util.AppLog
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 被协助端出帧服务：MediaProjection 抓屏 -> WebRTC 纹理或兼容 JPEG；
 * 同时在屏幕上叠加标注层。
 *
 * 兼容通道像素格式用 RGBA_8888 + Bitmap.compress(JPEG)：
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
    private var endBtn: EndButton? = null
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
    private var drainScheduled = false
    private var framePending = false
    @Volatile private var resizeGen = 0
    private var startedAt = 0L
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
        // 竖屏拖动过的高度可能超出横屏，旋转后回到右侧中点。
        endBtn?.let { button ->
            val lp = button.layoutParams as WindowManager.LayoutParams
            lp.y = 0
            getSystemService(WindowManager::class.java).updateViewLayout(button, lp)
        }
        // API 34+ 正常由 onCapturedContentResize 通知尺寸；部分 ROM 只回调方向变化，这里延后一拍兜底核对。
        main.postDelayed({
            if (!stopping) {
                val (w, h) = realSize()
                scheduleResize(w, h, "屏幕方向变化")
            }
        }, 200)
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
                scheduleResize(width, height, "采集内容尺寸变化")
            }
            override fun onCapturedContentVisibilityChanged(isAppVisible: Boolean) {
                AppLog.i("capture", "采集内容可见=$isAppVisible")
            }
            override fun onStop() {
                val gone = screenGone()
                AppLog.i("capture", "投屏被系统停止 screenGone=$gone")
                stopCapture(if (gone) Proto.R_LOCKED else Proto.R_SYSTEM)
            }
        }
        callback = cb
        mp.registerCallback(cb, main)

        startedAt = SystemClock.elapsedRealtime()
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
        s.launch { AssistLink.prefs.largeMode.collect { large -> endBtn?.applyEndButtonSize(large) } }
        s.launch { AssistLink.annotations.collect { state -> overlay?.show(state) } }
        s.launch {
            AssistLink.quality.collect { t ->
                if (t != tier) {
                    tier = t
                    if (rtc != null) {
                        worker?.post { if (!stopping && curW > 0) rtc?.resize(curW, curH, t) }
                    } else scheduleResize(sourceWidth, sourceHeight, "画质档位 $t")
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
        val edge = if (rtc != null) videoProfile("good").longEdge else legacyVideoProfile(tier).longEdge
        val (w, h) = videoSize(dw, dh, edge)
        val sameSize = curW == w && curH == h && display != null
        try {
            // 档位变了但缩放后尺寸碰巧相同时，也要把新的帧率和码率推给 WebRTC。
            rtc?.resize(w, h, tier)
        } catch (e: Exception) {
            AppLog.e("capture", "调整视频编码尺寸失败", e)
            return false
        }
        if (sameSize) return true
        var pendingReader: ImageReader? = null
        val oldReader = reader
        val oldW = curW
        val oldH = curH
        return try {
            val r = if (rtc != null) null else ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            pendingReader = r
            val target = rtc?.surface ?: requireNotNull(r).surface
            r?.setOnImageAvailableListener(imageListener, worker)
            if (display == null) {
                val created = mp.createVirtualDisplay(
                    "assist", w, h, resources.displayMetrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, target, null, worker,
                )
                if (created == null) {
                    pendingReader?.close()
                    pendingReader = null
                    AppLog.e("capture", "创建虚拟显示返回空对象")
                    return false
                }
                display = created
            } else {
                // 保留旧 Surface 完成 resize，再换到新尺寸的 Surface，失败时还能恢复旧绑定。
                display?.resize(w, h, resources.displayMetrics.densityDpi)
                display?.surface = target
            }
            reader = r
            pendingReader = null
            runCatching {
                oldReader?.setOnImageAvailableListener(null, null)
                oldReader?.close()
            }
            cachedJpeg = null
            lastHash = 0
            lastSend = 0L
            drainScheduled = false
            framePending = false
            worker?.removeCallbacks(drainLatest)
            viewport++
            curW = w
            curH = h
            val version = viewport
            main.post { if (!stopping) { AssistLink.updateMeta(Meta(w, h, dw, dh, version)); overlay?.show(AssistLink.annotations.value) } }
            true
        } catch (e: Exception) {
            pendingReader?.close()
            pendingReader = null
            AppLog.e("capture", "调整虚拟显示失败，尝试恢复原尺寸", e)
            // 临时调整失败不结束会话：尽量恢复旧尺寸和旧 Surface，再由上层重试。
            runCatching {
                if (display != null && oldW > 0 && oldH > 0) {
                    display?.resize(oldW, oldH, resources.displayMetrics.densityDpi)
                    val oldSurface = rtc?.surface ?: oldReader?.surface
                    if (oldSurface != null) display?.surface = oldSurface
                }
            }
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

    private val imageListener = ImageReader.OnImageAvailableListener { ir ->
        if (!stopping && ir === reader) {
            framePending = true
            scheduleNextFrame()
        }
    }

    private val drainLatest = Runnable {
        drainScheduled = false
        if (stopping || !framePending) return@Runnable
        framePending = false
        reader?.let { onImage(it) }
        if (framePending) scheduleNextFrame()
    }

    /** 只保留一个取帧任务。编码期间积压的回调只标记“有新帧”，不再逐个排队编码。 */
    private fun scheduleNextFrame() {
        if (stopping || drainScheduled || !framePending) return
        val w = worker ?: return
        val interval = (1000L / fpsOf(tier)).coerceAtLeast(1L)
        val wait = lastSend + interval - SystemClock.elapsedRealtime()
        drainScheduled = true
        if (wait > 0) w.postDelayed(drainLatest, wait) else w.post(drainLatest)
    }

    private fun onImage(ir: ImageReader) {
        if (stopping || ir !== reader) return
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
                lastSend = now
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
        } catch (e: OutOfMemoryError) {
            AppLog.e("capture", "出帧内存不足")
            bitmap?.recycle()
            bitmap = null
            compactPixels = null
            cachedJpeg = null
            lastHash = 0
            main.post { if (!stopping) stopCapture(Proto.R_ERROR) }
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
            reportCapture()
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

    /** 把最近编码耗时和实际发帧速度送到排障文本，避免只能在结束日志里看到。 */
    private fun reportCapture() {
        if (rtc != null) {
            AssistLink.reportCapture("${curW}x${curH}；档位 $tier；WebRTC 由引擎统计帧率与编码耗时")
            return
        }
        val now = SystemClock.elapsedRealtime()
        val secs = if (startedAt > 0 && now > startedAt) (now - startedAt) / 1000.0 else 0.0
        val fps = if (secs > 0) sent / secs else 0.0
        val avg = if (encN > 0) encMs / encN else 0L
        val fpsText = ((fps * 10).roundToInt() / 10.0).toString()
        AssistLink.reportCapture("${curW}x${curH}；档位 $tier；已发 $sent；跳过 $skipped；编码均值 ${avg}ms；平均 $fpsText 帧/秒")
    }

    /** 尺寸变化统一走重试流程；临时 resize 失败不直接结束整轮协助。 */
    private fun scheduleResize(width: Int, height: Int, reason: String) {
        if (width <= 0 || height <= 0 || stopping) return
        val gen = ++resizeGen
        worker?.post { applyResize(width, height, reason, gen, 0) }
    }

    private fun applyResize(width: Int, height: Int, reason: String, gen: Int, attempt: Int) {
        if (stopping || gen != resizeGen) return
        if (createDisplay(width, height)) return
        if (attempt < RESIZE_ATTEMPTS) {
            AppLog.i("capture", "尺寸调整失败 ${width}x${height}（$reason），重试 ${attempt + 1}/$RESIZE_ATTEMPTS")
            worker?.postDelayed({ applyResize(width, height, reason, gen, attempt + 1) }, 200L * (attempt + 1))
        } else {
            AppLog.e("capture", "尺寸调整持续失败 ${width}x${height}（$reason），暂停本轮采集")
            main.post { if (!stopping) stopCapture(Proto.R_SYSTEM) }
        }
    }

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

        // 轻点立即结束，沿右侧上下拖动可以让开其他应用的按钮。
        val btn = EndButton().apply {
            stateListAnimator = null
            minWidth = 0
            minHeight = 0
            text = "结束"
            contentDescription = "结束协助"
            applyEndButtonSize(AssistLink.prefs.largeMode.value)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 64 * resources.displayMetrics.density
                setColor(0xFFB32636.toInt())
                setStroke(resources.displayMetrics.density.toInt(), Color.WHITE)
            }
        }
        val blp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = (6 * resources.displayMetrics.density).toInt()
        }
        btn.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            if (view.isAttachedToWindow) endInset.value = view.width + blp.x
        }
        wm.addView(btn, blp)
        endBtn = btn
    }

    private inner class EndButton : Button(this@CaptureService) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
        private var downX = 0f
        private var downY = 0f
        private var startY = 0
        private var dragging = false

        override fun performClick(): Boolean {
            super.performClick()
            stopCapture(Proto.R_USER)
            return true
        }

        // 给手指轻微抖动留余量。拖动、取消和多点触摸都不触发结束。
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val lp = layoutParams as WindowManager.LayoutParams
            val dy = event.rawY - downY
            if (abs(dy) > slop || abs(event.rawX - downX) > slop) dragging = true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startY = lp.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> if (dragging && event.pointerCount == 1 && isAttachedToWindow) {
                    val limit = ((resources.displayMetrics.heightPixels - height) / 2 - lp.x).coerceAtLeast(0)
                    lp.y = (startY + dy.roundToInt()).coerceIn(-limit, limit)
                    getSystemService(WindowManager::class.java).updateViewLayout(this, lp)
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> dragging = true
                MotionEvent.ACTION_UP -> if (!dragging) performClick()
            }
            return true
        }
    }

    private fun EndButton.applyEndButtonSize(large: Boolean) {
        val density = resources.displayMetrics.density
        val inset = (9 * density).toInt()
        minimumWidth = ((if (large) 62 else 50) * density).toInt()
        minimumHeight = minimumWidth
        setPadding(inset, inset / 2, inset, inset / 2)
        textSize = if (large) 20f else 16f
        isSingleLine = true
    }

    private fun removeOverlay() {
        val wm = getSystemService(WindowManager::class.java)
        overlay?.let { runCatching { wm.removeView(it) } }
        endBtn?.let { runCatching { wm.removeView(it) } }
        overlay = null
        endBtn = null
        endInset.value = 0
    }

    // ------------------------------------------------------------------ 停止

    private fun stopCapture(reason: String) {
        if (stopping) return
        stopping = true
        reportCapture()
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
        captureWorker?.removeCallbacks(drainLatest)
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
        private val endInset = MutableStateFlow(0)
        internal val endButtonInsetPx = endInset.asStateFlow()
        val active: Boolean get() = instance.get()?.let { it.projection != null && !it.stopping } == true
        fun stopNow(reason: String) { instance.get()?.stopCapture(reason) }

        private const val RESIZE_ATTEMPTS = 3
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
