package com.lcw.assist.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.lcw.assist.App
import com.lcw.assist.BuildConfig
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.RelayClient
import com.lcw.assist.service.CaptureService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Session
import com.lcw.assist.util.AppLog
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal data class AppRelease(val code: Long, val name: String, val apk: String,
    val sha256: String, val size: Long, val notes: String, val minSdk: Int = 24) {
    init {
        require(code > 0 && name.length in 1..32 && notes.length <= 4096)
        require(apk.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.apk")))
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")) && size in 1..128L * 1024 * 1024)
        require(minSdk >= 24)
    }
}

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val bytes: Long) : UpdateState
    data class Ready(val release: AppRelease) : UpdateState
    data class Failed(val message: String, val retry: AppRelease? = null) : UpdateState
}

internal interface UpdateSource {
    fun latest(): AppRelease
    fun download(release: AppRelease, target: File, progress: (Long) -> Unit)
    fun cancel()
}

/**
 * 复用 AssistLink 已经建好的证书固定客户端。单独再 new 一个 RelayClient + Prefs + OkHttpClient
 * 会把 TLS 上下文、连接池和线程池都翻倍，而且那份构造是同步的。
 */
internal class ServerUpdateSource(client: OkHttpClient) : UpdateSource {
    private val base = "https://${Config.DEFAULT_HOST}:${Config.DEFAULT_PORT}/assist/updates/"
    private val http: OkHttpClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val active = AtomicReference<Call?>()

    private fun <T> request(name: String, timeout: Long, read: (okhttp3.Response) -> T): T {
        val call = http.newBuilder().callTimeout(timeout, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(base + name).header("Cache-Control", "no-cache").build())
        active.set(call)
        try {
            return call.execute().use {
                if (!it.isSuccessful) throw IOException("更新服务返回 ${it.code}，请稍后重试")
                read(it)
            }
        } finally { active.compareAndSet(call, null) }
    }

    override fun latest(): AppRelease = request("latest.json", 15) { response ->
        val source = response.body?.source() ?: throw IOException("更新信息为空")
        source.request(65537)
        if (source.buffer.size > 65536) throw IOException("更新信息过大")
        val json = JSONObject(source.buffer.readUtf8())
        AppRelease(json.getLong("versionCode"), json.getString("versionName"), json.getString("apk"),
            json.getString("sha256"), json.getLong("size"), json.optString("notes"), json.optInt("minSdk", 24))
    }

    override fun download(release: AppRelease, target: File, progress: (Long) -> Unit) {
        request(release.apk, 300) { response ->
            val body = response.body ?: throw IOException("安装包为空")
            if (body.contentLength() >= 0 && body.contentLength() != release.size) throw IOException("安装包大小不符，请重试")
            body.byteStream().use { input -> target.outputStream().use { output ->
                val buffer = ByteArray(32768)
                var count = 0L
                var notified = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    count += read
                    if (count > release.size) throw IOException("安装包大小不符，请重试")
                    output.write(buffer, 0, read)
                    if (count - notified >= 65536 || count == release.size) { progress(count); notified = count }
                }
                if (count != release.size) throw IOException("下载未完成，请重试")
            } }
        }
    }

    override fun cancel() { active.getAndSet(null)?.cancel() }
}

internal fun verifyUpdateApk(context: Context, file: File, release: AppRelease, currentCode: Long) {
    if (file.length() != release.size) throw IOException("安装包大小不符，请重新下载")
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(32768)
        while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    if (!hash.equals(release.sha256, true)) throw IOException("安装包校验失败，请重新下载")
    @Suppress("DEPRECATION")
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val pm = context.packageManager
    val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("安装包无法识别")
    val installed = pm.getPackageInfo(context.packageName, flags)
    @Suppress("DEPRECATION")
    fun signers(info: android.content.pm.PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
            .orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).contentToString() }.toSet()
    if (archive.packageName != context.packageName || PackageInfoCompat.getLongVersionCode(archive) != release.code ||
        archive.versionName != release.name || release.code <= currentCode || signers(archive).isEmpty() ||
        signers(archive) != signers(installed)) throw IOException("安装包版本或签名不符，请重新下载")
}

internal class UpdateManager(private val context: Context, private val source: UpdateSource,
    private val currentCode: Long = BuildConfig.VERSION_CODE.toLong(),
    private val verify: (File, AppRelease) -> Unit = { file, release -> verifyUpdateApk(context, file, release, currentCode) }) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()
    private var operation: Job? = null
    private var generation = 0
    private var lastAutoCheck: Long? = null
    private val directory = File(context.cacheDir, "updates")
    private val apk get() = File(directory, "update.apk")

    fun check(automatic: Boolean = false) {
        if (operation?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (automatic && (lastAutoCheck?.let { now - it < 6 * 60 * 60 * 1000L } == true ||
                _state.value is UpdateState.Ready || _state.value is UpdateState.Available)) return
        if (automatic) lastAutoCheck = now
        val gen = ++generation
        _state.value = UpdateState.Checking
        operation = scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { source.latest() }
                if (release.code <= currentCode) { _state.value = UpdateState.Current; return@launch }
                if (release.minSdk > Build.VERSION.SDK_INT) throw IOException("新版本需要更新的 Android 系统")
                val cached = withContext(Dispatchers.IO) { apk.exists() && runCatching { verify(apk, release) }.isSuccess }
                if (gen == generation) _state.value = if (cached) UpdateState.Ready(release) else UpdateState.Available(release)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (gen == generation) _state.value = UpdateState.Failed(updateError(e)) }
        }
    }

    fun download() {
        if (operation?.isActive == true) return
        val release = when (val current = _state.value) {
            is UpdateState.Available -> current.release
            is UpdateState.Failed -> current.retry
            else -> null
        } ?: return
        if (AssistLink.session.value != Session.IDLE) return
        val gen = ++generation
        _state.value = UpdateState.Downloading(release, 0)
        operation = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    val part = File(directory, "update-$gen.part")
                    try {
                        source.download(release, part) { count ->
                            ensureActive()
                            launch(Dispatchers.Main.immediate) {
                                if (gen == generation && _state.value is UpdateState.Downloading)
                                    _state.value = UpdateState.Downloading(release, count)
                            }
                        }
                        ensureActive()
                        verify(part, release)
                        ensureActive()
                        if (!part.renameTo(apk)) throw IOException("无法保存安装包，请重试")
                    } finally {
                        part.delete()
                    }
                }
                if (gen == generation) _state.value = UpdateState.Ready(release)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (gen == generation) _state.value = UpdateState.Failed(updateError(e), release) }
        }
    }

    fun cancel() {
        val release = (_state.value as? UpdateState.Downloading)?.release ?: return
        generation++
        source.cancel(); operation?.cancel()
        _state.value = UpdateState.Available(release)
    }

    fun install(onError: (String) -> Unit) {
        val release = (_state.value as? UpdateState.Ready)?.release ?: return
        if (operation?.isActive == true) return
        if (AssistLink.session.value != Session.IDLE || CaptureService.active) { onError("请先结束协助再安装更新"); return }
        operation = scope.launch {
            try {
                withContext(Dispatchers.IO) { verify(apk, release) }
                if (AssistLink.session.value != Session.IDLE || CaptureService.active) { onError("请先结束协助再安装更新"); return@launch }
                context.startActivity(installIntent(context, apk).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                val message = "无法打开安装，请重新下载或检查安装权限"
                _state.value = UpdateState.Failed(message, release)
                onError(message)
            }
        }
    }

    private fun updateError(error: Exception): String {
        AppLog.e("update", "更新失败", error)
        return if (error is IOException && error.message?.any { it.code in 0x4e00..0x9fff } == true)
            error.message!! else "更新失败，请检查网络后重试"
    }
}

internal fun installIntent(context: Context, file: File): Intent = Intent(Intent.ACTION_VIEW)
    .setDataAndType(FileProvider.getUriForFile(context, context.packageName + ".updates", file), "application/vnd.android.package-archive")
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

internal object AppUpdates {
    val manager by lazy { UpdateManager(App.app, ServerUpdateSource(AssistLink.httpClient)) }
}

class UpdateFileProvider : FileProvider()
