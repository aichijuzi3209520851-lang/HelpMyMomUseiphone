package com.lcw.assist

import androidx.core.net.toUri

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.hardware.input.InputManager
import android.os.SystemClock
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.roundToInt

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
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var overlay: InkOverlayView? = null
    private var endBtn: View? = null
    private var scope: CoroutineScope? = null
    private var bitmap: Bitmap? = null
    private var rowTmp: ByteArray? = null
    private var compactPixels: ByteArray? = null
    private val encodeBuffer = ByteArrayOutputStream()
    private var cachedJpeg: ByteArray? = null
    private var capturedAt = 0L
    private var viewport = 0

    @Volatile private var stopping = false
    @Volatile private var videoOpen = false
    @Volatile private var tier = "good"
    @Volatile private var sent = 0L
    @Volatile private var skipped = 0L
    private var curW = 0
    private var curH = 0
    private var lastOrientation = 0
    private var lastSend = 0L
    private var lastHash = 0
    private var lastJpegAt = 0L
    private var encMs = 0L
    private var encN = 0
    private var hashBuf: ByteArray? = null

    private val ticker = object : Runnable {
        override fun run() {
            overlay?.tick()
            if (!Settings.canDrawOverlays(this@CaptureService)) { stopCapture(Proto.R_PERMISSION); return }
            // 系统在锁屏时会自动停止投屏并回调 onStop；这里再加一道保险，
            // 个别 ROM 不回调时也能及时收尾并给出"继续"入口
            if (!stopping && screenGone()) {
                stopCapture(Proto.R_LOCKED)
                return
            }
            main.postDelayed(this, 50)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Link.setup(this)
        instance = java.lang.ref.WeakReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_STOP) {
            stopCapture(Proto.R_USER)
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        // 只有在"已同意"状态下才允许开始抓屏（请求可能已经超时或被取消）
        if (!Link.canUseConsent(intent?.getLongExtra("sid", 0) ?: 0)) {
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
        catch (e: Exception) { Logx.e("capture", "投屏启动失败", e); stopCapture(Proto.R_SERVICE) }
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
            this, 22, Intent(this, ActionReceiver::class.java).setAction(LinkService.ACT_END)
                .setData(("assist://capture/end/${Link.sid}").toUri())
                .putExtra("sid", Link.sid), pi
        )
        val n = NotificationCompat.Builder(this, App.CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_assist)
            .setContentTitle("正在被对方协助")
            .setContentText("屏幕上彩色的标记是对方画的。点边缘的 ✕ 可以结束")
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
            Logx.e("capture", "获取投屏令牌失败", e)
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
                Logx.i("capture", "投屏被系统停止 screenGone=$gone")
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
            if (!createDisplay(initialW, initialH)) main.post { stopCapture(Proto.R_ERROR) }
            else main.post { if (!stopping) Link.openVideoSender { onVideoOpen() } }
        }
        worker?.postDelayed(heartbeat, 2000)

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch { Link.annotations.collect { state -> overlay?.show(state) } }
        s.launch {
            Link.quality.collect { t ->
                if (t != tier) {
                    tier = t
                    Logx.i("capture", "画质档位=$t")
                }
            }
        }
        s.launch {
            Link.session.collect {
                // 会话结束时按真实原因收尾（对端离线、锁屏、对方结束……），日志和提示才对得上
                if (it == Session.IDLE) stopCapture(Link.endedReason.value ?: Proto.R_USER)
            }
        }
        main.post(ticker)
    }

    private fun onVideoOpen() {
        videoOpen = true
        val (dw, dh) = realSize()
        Link.captureStarted(Meta(curW, curH, dw, dh, viewport))
        Logx.i("capture", "视频通道已打开 ${curW}x${curH}")
    }

    /** 屏幕已熄灭或已锁定：继续抓屏没有意义，协助只能中断。 */
    private fun screenGone(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return !pm.isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }

    // ------------------------------------------------------------------ 抓屏

    private fun createDisplay(dw: Int, dh: Int): Boolean {
        if (stopping) return false
        val mp = projection ?: return false
        val (w, h) = scaled(dw, dh, CAPTURE_LONG_EDGE)
        if (curW == w && curH == h && display != null) return true
        var pendingReader: ImageReader? = null
        return try {
            val oldReader = reader
            val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            pendingReader = r
            r.setOnImageAvailableListener({ ir -> onImage(ir) }, worker)
            if (display == null) {
                display = mp.createVirtualDisplay(
                    "assist", w, h, resources.displayMetrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, worker,
                )
            } else {
                display?.surface = null
                display?.resize(w, h, resources.displayMetrics.densityDpi)
                display?.surface = r.surface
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
            main.post { if (!stopping) { Link.updateMeta(Meta(w, h, dw, dh, version)); overlay?.show(Link.annotations.value) } }
            true
        } catch (e: Exception) {
            pendingReader?.close()
            Logx.e("capture", "创建虚拟显示失败", e)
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

    private fun onImage(ir: ImageReader) {
        // 虚拟显示重建时 ImageReader 可能已经被关闭。这里必须兜住异常：
        // 工作线程里的未捕获异常会直接带倒整个进程。
        val image = try {
            ir.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            if (!videoOpen || stopping) return
            val acquiredAt = System.currentTimeMillis()
            val now = SystemClock.elapsedRealtime()
            if (now - lastSend < 1000L / fpsOf(tier)) return
            val w = image.width
            val h = image.height
            val plane = image.planes[0]
            if (plane.pixelStride != 4) {
                Logx.e("capture", "意外的像素格式 stride=${plane.pixelStride}")
                main.post { stopCapture(Proto.R_ERROR) }
                return
            }
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val rowBytes = w * 4
            if (buf.capacity() < (h - 1) * rowStride + rowBytes) {
                Logx.e("capture", "缓冲区过小 cap=${buf.capacity()} 需要=${(h - 1) * rowStride + rowBytes}")
                main.post { stopCapture(Proto.R_ERROR) }
                return
            }
            val hash = cheapHash(buf, w, h, rowStride)
            // 画面没变就不发；超过 2 秒补发一帧，让对方知道连接还活着
            if (hash == lastHash && cachedJpeg != null) {
                skipped++
                return
            }
            val t0 = SystemClock.elapsedRealtime()
            var bmp = bitmap
            if (bmp == null || bmp.width != w || bmp.height != h) {
                bmp?.recycle()
                bmp = createBitmap(w, h)
                bitmap = bmp
            }
            if (rowStride == rowBytes) {
                buf.position(0)
                buf.limit(rowBytes * h)
                bmp.copyPixelsFromBuffer(buf)
            } else {
                // 行尾有填充：先按行压紧再拷进 Bitmap
                val compact = compactPixels?.takeIf { it.size == rowBytes * h }
                    ?: ByteArray(rowBytes * h).also { compactPixels = it }
                val tmp = rowTmp?.takeIf { it.size >= rowBytes } ?: ByteArray(rowBytes).also { rowTmp = it }
                for (r in 0 until h) {
                    buf.position(r * rowStride)
                    buf.get(tmp, 0, rowBytes)
                    System.arraycopy(tmp, 0, compact, r * rowBytes, rowBytes)
                }
                bmp.copyPixelsFromBuffer(ByteBuffer.wrap(compact))
            }
            val k = max(w, h).toFloat() / longEdgeOf(tier)
            val jpeg = if (k > 1.05f) {
                val ow = max(2, ((w / k).roundToInt() / 2) * 2)
                val oh = max(2, ((h / k).roundToInt() / 2) * 2)
                val small = bmp.scale(ow, oh)
                try {
                    compress(small)
                } finally {
                    small.recycle()
                }
            } else {
                compress(bmp)
            }
            encMs += SystemClock.elapsedRealtime() - t0
            encN++
            lastHash = hash
            lastJpegAt = now
            lastSend = now
            cachedJpeg = jpeg
            capturedAt = acquiredAt
            if (Link.sendFrame(jpeg, acquiredAt)) sent++ else skipped++
        } catch (e: Exception) {
            Logx.e("capture", "出帧失败", e)
        } finally {
            image.close()
        }
    }

    private fun compress(bmp: Bitmap): ByteArray {
        encodeBuffer.reset()
        bmp.compress(Bitmap.CompressFormat.JPEG, qualityOf(tier), encodeBuffer)
        return encodeBuffer.toByteArray()
    }

    /**
     * 整帧 CRC32，用来判断"画面有没有变"。覆盖每一个字节：输入一个字符、
     * 弹出一个图标这种小范围变化也能立刻察觉。
     * （抽样哈希会漏掉小范围变化，对方看到的画面最多滞后 2 秒。）
     */
    private fun cheapHash(buf: ByteBuffer, w: Int, h: Int, rowStride: Int): Int {
        val bytes = w * 4
        val tmp = hashBuf?.takeIf { it.size >= bytes } ?: ByteArray(bytes).also { hashBuf = it }
        val crc = CRC32()
        for (row in 0 until h) { buf.position(row * rowStride); buf.get(tmp, 0, bytes); crc.update(tmp, 0, bytes) }
        return crc.value.toInt()
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (stopping) return
            val bytes = cachedJpeg
            val now = SystemClock.elapsedRealtime()
            if (bytes != null && videoOpen && now - lastSend >= 2000) {
                if (Link.sendFrame(bytes, capturedAt)) sent++ else skipped++
                lastSend = now
            }
            worker?.postDelayed(this, 1000)
        }
    }

    private fun fpsOf(t: String) = when (t) {
        "good" -> 10
        "mid" -> 6
        else -> 4
    }

    private fun qualityOf(t: String) = when (t) {
        "good" -> 60
        "mid" -> 50
        else -> 35
    }

    private fun longEdgeOf(t: String) = if (t == "bad") 900 else CAPTURE_LONG_EDGE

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
            Logx.i("overlay", "没有悬浮窗权限，标注层不显示")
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
        v.show(Link.annotations.value)
        lp.alpha = if (Build.VERSION.SDK_INT >= 31) minOf(0.75f, getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch) else 0.75f
        wm.addView(v, lp)
        overlay = v

        // 结束按钮：贴在右边缘、略高于中线，尽量不挡内容
        val size = (48 * resources.displayMetrics.density).toInt()
        val btn = TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xB0000000.toInt())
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
        Logx.i(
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
        Link.captureEnded(reason)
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
        private const val CAPTURE_LONG_EDGE = 1180

        fun start(ctx: Context, code: Int, data: Intent, sid: Long) {
            val i = Intent(ctx, CaptureService::class.java)
                .putExtra("sid", sid)
                .putExtra(EXTRA_CODE, code)
                .putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(ctx, i)
        }
    }
}
