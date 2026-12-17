package com.lcw.assist

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.Proto
import com.lcw.assist.service.AssistAccessibilityService
import com.lcw.assist.service.AssistLinkService
import com.lcw.assist.service.CaptureService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.ConnectionState
import com.lcw.assist.session.Perms
import com.lcw.assist.session.Session
import com.lcw.assist.session.SessionTiming
import com.lcw.assist.session.WaitPhase
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.AnimatedDots
import com.lcw.assist.ui.AppUpdatePrompt
import com.lcw.assist.ui.AssistBar
import com.lcw.assist.ui.AssistCard
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ContextHelp
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.LocalLargeMode
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.OnboardingScreen
import com.lcw.assist.ui.PeerHeader
import com.lcw.assist.ui.ReceiveControl
import com.lcw.assist.ui.RoleScreen
import com.lcw.assist.ui.SettingsScreen
import com.lcw.assist.ui.SetupSteps
import com.lcw.assist.ui.SpringFeedback
import com.lcw.assist.ui.StatusCard
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.Ui
import com.lcw.assist.ui.assistanceStatus
import com.lcw.assist.ui.glass
import com.lcw.assist.ui.touchSize
import com.lcw.assist.update.AppUpdates
import com.lcw.assist.util.AppLog
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var confirmExit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.DKGRAY),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.DKGRAY),
        )
        // 返回键：已选角色时退回角色选择；被协助端在协助中按返回则提示
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (AssistLink.prefs.role != null && !AssistLink.prefs.paired) {
                    if (AssistLink.session.value == Session.LIVE && AssistLink.isHelpee) {
                        AssistLink.emitToast("协助中，点击屏幕右侧红色按钮即可结束")
                    } else {
                        AssistLink.prefs.role = null
                        recreate()
                    }
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        setContent { AssistTheme { Root() } }
    }

    override fun onStart() {
        super.onStart()
        AssistLink.setRequestUiVisible(true)
        if (AssistLink.isHelpee && AssistLink.prefs.paired && AssistLink.prefs.receiveEnabled) AssistLinkService.start(this)
        AssistLink.acquire()
        if (AssistLink.session.value == Session.IDLE) AppUpdates.manager.check(automatic = true)
    }

    override fun onStop() {
        AssistLink.setRequestUiVisible(false)
        super.onStop()
        AssistLink.release()
    }
}

@Composable
fun Root() {
    val ctx = LocalContext.current
    var onboarded by remember { mutableStateOf(AssistLink.prefs.onboarded) }
    var role by remember { mutableStateOf(AssistLink.prefs.role) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var updateFirst by rememberSaveable { mutableStateOf(false) }
    var setupActive by rememberSaveable { mutableStateOf(!AssistLink.prefs.paired) }
    val paired by AssistLink.paired.collectAsState()
    val profileRevision by AssistLink.profileRevision.collectAsState()
    LaunchedEffect(profileRevision) { role = AssistLink.prefs.role; onboarded = AssistLink.prefs.onboarded }
    val session by AssistLink.session.collectAsState()
    val peerName by AssistLink.peerName.collectAsState()

    AppUpdatePrompt(enabled = onboarded && !showSettings && (paired || role == null)) { updateFirst = true; showSettings = true }

    // 配对完成后立刻拉起常驻前台服务：之后对方随时能发起协助，不依赖本页面开着
    LaunchedEffect(role, paired) {
        if (role == "helpee" && paired && AssistLink.prefs.receiveEnabled) AssistLinkService.start(ctx)
    }
    LaunchedEffect(Unit) { AssistLink.toast.collect { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() } }
    LaunchedEffect(session) {
        if (session == Session.LIVE && AssistLink.isController && (ctx as ComponentActivity).lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            ctx.startActivity(Intent(ctx, AssistActivity::class.java))
        }
    }

    LaunchedEffect(session) {
        if (AssistLink.isHelpee && session == Session.REQUESTED) showSettings = false
    }
    if (!onboarded && AssistLink.isHelpee && session == Session.REQUESTED) {
        AlertDialog(onDismissRequest = {}, shape = Ui.CardShape, containerColor = Ui.Card,
            title = { Text("收到协助请求") },
            text = { Text("$peerName 想帮你看屏幕。${AssistLink.sharingNotice}同意后还需要完成系统屏幕共享授权。",
                modifier = Modifier.verticalScroll(rememberScrollState()), fontSize = 18.sp) },
            confirmButton = { TextButton(onClick = {
                ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_ACCEPT).putExtra("sid", AssistLink.sid))
            }) { Text("同意共享屏幕", fontSize = 20.sp) } },
            dismissButton = { TextButton(onClick = { AssistLink.decline() }) { Text("暂不接受", fontSize = 18.sp) } })
    }

    // 首次启动先介绍用途，随后按角色配置。
    if (!onboarded) {
        OnboardingScreen {
            AssistLink.prefs.onboarded = true
            onboarded = true
        }
        return
    }

    androidx.activity.compose.BackHandler(showSettings) { showSettings = false }
    if (showSettings) {
        SettingsScreen(
            updateFirst = updateFirst,
            onBack = { showSettings = false },
            onReplayGuide = {
                showSettings = false
                AssistLink.prefs.onboarded = false
                onboarded = false
            },
        )
        return
    }

    var adding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(session, paired) { if (session != Session.IDLE || !paired) adding = false }
    androidx.activity.compose.BackHandler(adding) { adding = false }
    val canGoBack = role != null
    val shortLandscape = with(LocalWindowInfo.current.containerDpSize) { width >= 520.dp && height < 450.dp }
    Box(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = if (canGoBack) 620.dp else 1040.dp).fillMaxSize()) {
            if (canGoBack) {
                AssistBar(
                    title = when {
                        role == "controller" -> "帮助家人"
                        session != Session.REQUESTED -> "请家人帮忙"
                        shortLandscape -> "尾号 ${AssistLink.prefs.peerId?.takeLast(4)}"
                        LocalDensity.current.fontScale > 1.55f -> "请求"
                        else -> "协助请求"
                    },
                    onBack = {
                        if (adding) adding = false else if (!paired) { AssistLink.prefs.role = null; role = null } else (ctx as? android.app.Activity)?.finish()
                    },
                    onSettings = { adding = false; updateFirst = false; showSettings = true },
                )
            }
            val family: @Composable () -> Unit = { FamilyBar(profileRevision) { adding = true } }
            Box(Modifier.weight(1f)) {
                when {
                    adding && session == Session.IDLE -> if (AssistLink.isController) ClaimScreen { adding = false } else PairScreen { adding = false }
                    role == null -> RoleScreen(
                        onPick = { r ->
                            setupActive = true
                            AssistLink.prefs.role = r
                            role = r
                        },
                        onSettings = { adding = false; updateFirst = false; showSettings = true },
                    )
                    !paired -> if (AssistLink.isController) ClaimScreen()
                    else PairScreen()
                    AssistLink.isController -> ControllerHome(setup = setupActive, onSetupDone = { setupActive = false }, family = family)
                    else -> HelpeeHome(shortLandscape, setup = setupActive, onSetupDone = { setupActive = false }, family = family)
                }
            }
            // 长说明和超大系统字号都不能把拒绝、停止操作卷出屏幕。
            if (paired && AssistLink.isHelpee && session != Session.IDLE) {
                val incoming = session == Session.REQUESTED
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (incoming && shortLandscape) ShareOnlyButton(Modifier.weight(2.2f))
                    ActionButton(if (incoming) "暂不接受" else "结束协助",
                        { if (incoming) AssistLink.decline() else AssistLink.endSession() },
                        Modifier.weight(1f), danger = true, outlined = incoming)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 公共小件

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FamilyBar(revision: Int, add: () -> Unit) {
    val people = remember(revision) { AssistLink.prefs.family() }
    val online by AssistLink.onlineFamily.collectAsState()
    val activeOnline by AssistLink.peerOnline.collectAsState()
    val busy by AssistLink.unpairing.collectAsState()
    var show by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Prefs.Family?>(null) }
    // 窄屏 + 大字体时两个按钮放不下一行；用 FlowRow 整体换行，
    // 而不是让"＋ 添加家人"在按钮内部断成"＋ 添加 / 家人"这种孤字。
    FlowRow(
        Modifier.fillMaxWidth().glass().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = { show = true }, enabled = !busy, modifier = Modifier.heightIn(min = touchSize)) {
            Text("我的家人（${people.size}）", fontSize = 17.sp)
        }
        TextButton(onClick = add, enabled = !busy, modifier = Modifier.heightIn(min = touchSize)) {
            Text("＋ 添加家人", fontSize = 17.sp)
        }
    }
    if (show) AlertDialog(onDismissRequest = { show = false }, shape = Ui.CardShape, containerColor = Ui.Card,
        title = { Text("我的家人") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (AssistLink.isHelpee) "开启接收后，每位家人都能发来请求，一次只接受一人。" else "选择本次要帮助的家人。")
                people.forEachIndexed { index, person ->
                    val status = when {
                        index == 0 -> if (activeOnline) "在线" else "离线"
                        AssistLink.isController -> "点击切换"
                        person.id in online -> "在线"
                        else -> "离线"
                    }
                    Text("${person.name} · ${person.id.takeLast(4)}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    // 窄屏 + 大字体时"当前 · 离线"和"解除配对"挤在一行会把后者断成孤字
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (index != 0 && AssistLink.isController) {
                            TextButton(onClick = { AssistLink.choose(person); show = false }, modifier = Modifier.heightIn(min = touchSize)) {
                                Text(status)
                            }
                        } else Text(if (index == 0) "当前 · $status" else status, color = Ui.TextSecondary)
                        TextButton(onClick = { remove = person }, modifier = Modifier.heightIn(min = touchSize)) { Text("解除配对", color = Ui.Red) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }, modifier = Modifier.heightIn(min = touchSize)) { Text("完成") } })
    remove?.let { person ->
        AssistDialog("解除配对？", "将解除与${person.name}的配对。其余家人仍会保留，再次添加需要新的配对码。",
            "确认解除", danger = true, onConfirm = {
                if (person in AssistLink.prefs.family()) {
                    AssistLink.choose(person)
                    AssistLink.unpair {}
                }
                show = false
            }, onDismiss = { remove = null })
    }
}

// ---------------------------------------------------------------------- 配对码小件

@Composable
private fun DigitBoxes(
    code: String,
    activeColor: Color,
    modifier: Modifier = Modifier,
    showCursor: Boolean = false,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = if (maxWidth < 300.dp) 4.dp else 8.dp
        val digitWidth = (maxWidth - gap * 5) / 6
        // 六位始终按读码顺序排成一行，按格子宽度限制极端系统字号下的数字上限。
        val textSize = with(LocalDensity.current) { minOf(30.sp.toDp(), digitWidth * 1.28f).toSp() }
        val shape = RoundedCornerShape(14.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            repeat(6) { i ->
                val ch = code.getOrNull(i)
                val active = showCursor && i == code.length
                val border by animateColorAsState(if (ch != null || active) activeColor else Ui.Border, tween(180), label = "digitBorder")
                Box(Modifier.weight(1f).heightIn(min = if (LocalLargeMode.current) 78.dp else 64.dp)
                    .clip(shape).background(if (active) Ui.PrimaryBg else Color.White.copy(alpha = 0.9f))
                    .border(if (active) 2.dp else 1.dp, border, shape)
                    .clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    if (ch != null) {
                        SpringFeedback(ch) { Text(ch.toString(), fontSize = textSize, fontWeight = FontWeight.Bold, color = Ui.TextPrimary) }
                    } else if (active) {
                        Box(Modifier.width(2.dp).height(30.dp).background(activeColor))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 配对（被协助端出示）

@Composable
private fun PairScreen(done: () -> Unit = {}) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var retry by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var remaining by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    DisposableEffect(retry) {
        code = ""
        err = null
        val cancel = AssistLink.pair(
            onCode = { c, exp -> code = c; remaining = exp },
            onDone = done,
            onError = { m -> err = m },
        )
        onDispose { cancel() }
    }
    LaunchedEffect(code) {
        val deadline = android.os.SystemClock.elapsedRealtime() + remaining * 1000L
        while (code.isNotEmpty() && remaining > 0) { delay(250); remaining = ((deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0) / 1000).toInt() }
        if (code.isNotEmpty() && remaining == 0) { err = "配对码已过期"; AssistLink.cancelPair() }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        AssistCard { SetupSteps(controller = false, paired = false) }
        Spacer(Modifier.height(20.dp))
        Text("告诉家人配对码", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("对方会看到本机名称：${AssistLink.prefs.deviceName}", fontSize = 14.sp, color = Ui.TextSecondary)
        Spacer(Modifier.height(26.dp))
        DigitBoxes(code, Ui.PrimaryDark, Modifier.semantics { contentDescription = "配对码 $code" })
        Spacer(Modifier.height(24.dp))
        val e = err
        if (e != null) {
            Text(e, color = Ui.Red, fontSize = 16.sp)
            Spacer(Modifier.height(14.dp))
            ActionButton("重新获取配对码", { retry++ }, Modifier.fillMaxWidth())
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedDots()
                Spacer(Modifier.width(10.dp))
                Text("等待输入 · ${remaining / 60}分${remaining % 60}秒", fontSize = 16.sp, color = Ui.TextSecondary)
            }
            Spacer(Modifier.height(14.dp))
            CopyDoneButton("复制配对码", enabled = code.length == 6) {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("pair", code))
            }

        }
        ContextHelp("家人在自己的手机上选择“帮助家人”，输入这 6 位配对码。\n\n配对码过期后，点击重新获取即可。", "家人如何配对？")
    }
}

// ---------------------------------------------------------------------- 配对（协助端输入）

@Composable
private fun ClaimScreen(done: () -> Unit = {}) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var cancelClaim by remember { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(Unit) { onDispose { cancelClaim?.invoke() } }

    fun submit() {
        if (busy || code.length != 6) return
        busy = true
        cancelClaim = AssistLink.claim(
            code,
            onDone = { busy = false; done() },
            onError = { m ->
                busy = false
                err = if (m.contains("404")) "配对码不对，或者已经过期" else "配对失败：$m"
            },
        )
    }

    // 输满 6 位自动开始配对；错了改一位重试即可
    LaunchedEffect(code) { if (code.length == 6) submit() }

    val scroll = rememberScrollState()
    LaunchedEffect(err) {
        if (err != null) {
            // 键盘弹出时 imePadding 压缩视口，错误文案正好落在被输入法遮住的边缘。
            // 等新文案完成测量后滚到底，把提示和"配对"按钮一起露出来。
            delay(120)
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(scroll)
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        AssistCard { SetupSteps(controller = true, paired = false) }
        Spacer(Modifier.height(20.dp))
        Text("输入配对码", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("本机名称：${AssistLink.prefs.deviceName}", fontSize = 14.sp, color = Ui.TextSecondary)
        Spacer(Modifier.height(26.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DigitBoxes(code, Ui.Primary, showCursor = true)
            // 输入框在数字格上层，整行均可点按或长按粘贴。
            BasicTextField(
                value = code,
                onValueChange = { v -> code = v.filter { it.isDigit() }.take(6); err = null },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 30.sp, lineHeight = 70.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (LocalLargeMode.current) 82.dp else 70.dp)
                    .semantics { contentDescription = "配对码输入框" },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "填满 6 位即配对",
            fontSize = 14.sp,
            color = Ui.TextTertiary,
        )
        if (code.length < 6) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val digits = (cm.primaryClip?.getItemAt(0)?.text ?: "").filter { it.isDigit() }
                    if (digits.length >= 6) {
                        code = digits.take(6).toString()
                        err = null
                    } else {
                        err = "剪贴板里没有找到 6 位数字"
                    }
                },
                shape = Ui.ChipShape, modifier = Modifier.heightIn(min = touchSize),
            ) { Text("粘贴", fontSize = 18.sp) }
        }
        val e = err
        if (e != null) {
            Spacer(Modifier.height(10.dp))
            Text(e, color = Ui.Red, fontSize = 15.sp)
        }
        Spacer(Modifier.height(26.dp))
        if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(bottom = 4.dp))
        ActionButton(if (busy) "正在配对…" else "配对", { submit() },
            enabled = code.length == 6 && !busy, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(18.dp))
        ContextHelp("让家人在自己的手机上选择“请家人帮忙”，然后把页面上的配对码告诉你。\n\n配对失败时可修改数字重试；如修改过服务器，请在设置中确认两台手机的地址一致。", "配对码在哪里？")
        Spacer(Modifier.height(10.dp))
    }
}

// ---------------------------------------------------------------------- 被协助端首页

@Composable
private fun currentPerms(): Perms {
    val ctx = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current as ComponentActivity
    var value by remember { mutableStateOf(Perms.snapshot(ctx)) }
    DisposableEffect(ctx) {
        val lifecycle = activity.lifecycle
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) { value = Perms.snapshot(ctx); AssistLink.sendPerms() } }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { while (true) { value = Perms.snapshot(ctx); delay(1000) } }
    return value
}

@Composable
private fun NotificationSetup(perms: Perms) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { AssistLink.sendPerms() }
    if (!perms.notif) {
        ActionButton("开启通知", onClick = {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openPerm(ctx, "notif")
        }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun SessionWait(timing: SessionTiming?, compact: Boolean = false) {
    val activity = androidx.activity.compose.LocalActivity.current as? ComponentActivity
    var visible by remember { mutableStateOf(activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, _ -> visible = activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(timing, visible) { while (visible && timing != null) { now = android.os.SystemClock.elapsedRealtime(); delay(250) } }
    if (timing != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!compact && visible && timing.phase != WaitPhase.PAUSED) CircularProgressIndicator(Modifier.size(24.dp))
        // 不设置 liveRegion，避免读屏每秒播报。
        val seconds = timing.remainingSeconds(now)
        Text(if (compact) "$seconds 秒" else "剩余 $seconds 秒", fontSize = 16.sp, color = Ui.TextSecondary)
    }
}

@Composable
private fun ShareOnlyButton(modifier: Modifier) {
    val ctx = LocalContext.current
    BoxWithConstraints(modifier) {
        val split = with(LocalDensity.current) { 19.sp.toDp() } * 12 + 32.dp > maxWidth
        val label = if (split) "仅共享屏幕\n（看屏与标注）" else "仅共享屏幕（看屏与标注）"
        ActionButton(label, {
            ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_ACCEPT)
                .putExtra("sid", AssistLink.sid))
        }, Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HelpeeHome(shortLandscape: Boolean, setup: Boolean, onSetupDone: () -> Unit, family: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val connection by AssistLink.connection.collectAsState()
    val peer by AssistLink.peerName.collectAsState()
    val session by AssistLink.session.collectAsState()
    val receiving by AssistLink.receiveEnabled.collectAsState()
    val recovering by AssistLink.recovering.collectAsState()
    val timing by AssistLink.timing.collectAsState()
    val reason by AssistLink.endedReason.collectAsState()
    val perms = currentPerms()
    val ready = receiving && connection == ConnectionState.CONNECTED && perms.service && perms.notif && perms.overlay
    val name = peer.ifEmpty { "已配对的家人" }
    val issue = when {
        !perms.notif -> "开启通知才能接收请求"
        !perms.overlay -> "开启悬浮窗才能显示家人的标记"
        !receiving -> "打开下方接收开关即可"
        !perms.service -> "接收服务未启动，请重试"
        else -> null
    }
    val scroll = key(session) { rememberScrollState() }
    val incoming = session == Session.REQUESTED
    // 悬浮结束按钮随字号改变宽度，接收开关和收回权限始终与其留出间隔。
    val endInset by CaptureService.endButtonInsetPx.collectAsState()
    val trailing = with(LocalDensity.current) { maxOf(20.dp, endInset.toDp() + 8.dp) }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 20.dp, end = trailing)
        .padding(vertical = if (shortLandscape) 4.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (incoming) 10.dp else 16.dp)) {
        if (session == Session.IDLE) PeerHeader(name, controller = false)
        val status = assistanceStatus(session, connection, recovering, ready, false, name, issue)
        if (incoming) {
            @Composable
            fun identity() {
                Text(status.title, fontSize = 20.sp, color = Ui.PrimaryDark, fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (shortLandscape) {
                Row(Modifier.fillMaxWidth().glass().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(0.38f)) { identity(); SessionWait(timing) }
                    Text(AssistLink.sharingNotice, fontSize = 14.sp, color = Ui.TextSecondary,
                        modifier = Modifier.weight(0.62f))
                }
            } else {
                AssistCard(padding = 12.dp) {
                    identity()
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.Center) {
                        Text("设备尾号 ${AssistLink.prefs.peerId?.takeLast(4)}", color = Ui.TextSecondary)
                        SessionWait(timing, compact = LocalDensity.current.fontScale > 1.55f)
                    }
                }
                NoticeBar(AssistLink.sharingNotice)
                ShareOnlyButton(Modifier.fillMaxWidth())
            }
        } else {
            StatusCard(status)
            SessionWait(timing)
        }
        when (session) {
            Session.REQUESTED -> {
                if (perms.a11y && AssistAccessibilityService.current != null) {
                    NoticeBar("允许代操作后，本机会先回到桌面。家人可以点击、滑动、返回或回桌面。请勿打开支付或密码页面。", tone = Tone.Warn)
                    ActionButton("共享并允许本次代操作", {
                        ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_ACCEPT)
                            .putExtra("sid", AssistLink.sid).putExtra("control", true))
                    }, Modifier.fillMaxWidth(), outlined = true)
                } else ActionButton(if (perms.a11y) "服务未连接，请重新开启无障碍" else "设置无障碍，允许代操作", { openPerm(ctx, "a11y") }, Modifier.fillMaxWidth(), outlined = true)
            }
            Session.PAUSED -> ActionButton("继续共享", { ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_RESUME).putExtra("sid", AssistLink.sid)) }, Modifier.fillMaxWidth())
            else -> Unit
        }
        if (session == Session.IDLE) {
            when {
                !perms.notif -> NotificationSetup(perms)
                !perms.overlay -> ActionButton("开启悬浮窗", { openPerm(ctx, "overlay") }, Modifier.fillMaxWidth())
                receiving && !perms.service -> ActionButton("重新启动接收", { AssistLink.setReceiving(true) }, Modifier.fillMaxWidth())
            }
        }
        val control by AssistLink.control.collectAsState()
        if (control && session == Session.LIVE) ActionButton("收回操作权限，继续看屏", { AssistLink.revokeControl() }, Modifier.fillMaxWidth(), outlined = true)
        ReceiveControl(receiving) { AssistLink.setReceiving(it) }
        if (session == Session.IDLE) family()
        if (session == Session.IDLE && receiving && perms.notif && perms.overlay && !perms.battery) {
            ActionButton("允许后台运行", { openPerm(ctx, "battery") }, Modifier.fillMaxWidth(), outlined = true)
            Text("关闭电池优化，降低切到相机、游戏等应用时协助被系统终止的概率。", color = Ui.TextSecondary)
        }
        if (session == Session.IDLE && !perms.a11y) {
            ActionButton("开启代操作权限（可选）", { openPerm(ctx, "a11y") }, Modifier.fillMaxWidth(), outlined = true)
            Text("在无障碍设置中开启「远程协助」。每次仍需你单独同意。", color = Ui.TextSecondary)
        }
        if (setup && session == Session.IDLE) {
            SetupSteps(false, true, perms.notif, perms.overlay, ready)
            if (perms.notif && perms.overlay) ActionButton("完成设置", onSetupDone, Modifier.fillMaxWidth())
        }
        if (session == Session.IDLE && reason != null) NoticeBar(reasonText(reason!!), tone = Tone.Info)
        ContextHelp("收到家人请求后，点击同意并完成系统共享授权。默认仅看屏，也可单独允许本次代操作。\n\n红色「结束」按钮可以上下拖动，轻点即可停止共享。涉及密码或支付时，请先停止共享。")
    }
}

@Composable
private fun ControllerHome(setup: Boolean, onSetupDone: () -> Unit, family: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val connection by AssistLink.connection.collectAsState()
    val online by AssistLink.peerOnline.collectAsState()
    val peer by AssistLink.peerName.collectAsState()
    val session by AssistLink.session.collectAsState()
    val remote by AssistLink.perms.collectAsState()
    val protocol by AssistLink.peerProtocol.collectAsState()
    val recovering by AssistLink.recovering.collectAsState()
    val timing by AssistLink.timing.collectAsState()
    val reason by AssistLink.endedReason.collectAsState()
    val perms = currentPerms()
    val p = remote
    val unavailable = when {
        !perms.notif -> "请先开启本机通知"
        connection != ConnectionState.CONNECTED -> "本机尚未连接服务器，请检查网络"
        !online -> "对方离线，请联系对方打开应用"
        protocol != Proto.VERSION -> "请双方更新到最新版再协助"
        p == null || !p.receive || !p.service -> "对方尚未开启接收协助"
        !p.notif || !p.overlay -> "对方尚未完成通知与悬浮窗设置"
        else -> null
    }
    var confirmEnd by remember { mutableStateOf(false) }
    val name = peer.ifEmpty { "已配对的家人" }
    val scroll = key(session) { rememberScrollState() }
    val short = LocalWindowInfo.current.containerDpSize.height < 450.dp
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp, vertical = if (short) 4.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 16.dp)) {
        val status = assistanceStatus(session, connection, recovering, unavailable == null, true, name, unavailable)
        if (session == Session.IDLE) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 520.dp || (short && maxWidth >= 448.dp)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PeerHeader(name, controller = true, online = online, modifier = Modifier.weight(1f))
                    StatusCard(status, Modifier.weight(1f))
                } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    PeerHeader(name, controller = true, online = online)
                    StatusCard(status)
                }
            }
        } else {
            StatusCard(if (session == Session.LIVE && !recovering) status else status.copy(detail = "$name · ${status.detail}"))
        }
        if (session == Session.IDLE) NotificationSetup(perms)
        SessionWait(timing)
        when (session) {
            Session.IDLE -> {
                ActionButton("开始帮助", { AssistLink.request() }, Modifier.fillMaxWidth(), enabled = unavailable == null)
                if (reason != null) NoticeBar(reasonText(reason!!))
                family()
            }
            Session.REQUESTED, Session.ACCEPTED -> ActionButton("取消请求", { AssistLink.endSession() }, Modifier.fillMaxWidth(), outlined = true)
            Session.LIVE, Session.PAUSED -> {
                ActionButton("返回看屏", { ctx.startActivity(Intent(ctx, AssistActivity::class.java)) }, Modifier.fillMaxWidth())
                ActionButton("结束协助", { confirmEnd = true }, Modifier.fillMaxWidth(), danger = true)
            }
        }
        if (session != Session.IDLE) NotificationSetup(perms)
        if (setup && session == Session.IDLE) {
            SetupSteps(true, true, perms.notif, ready = perms.notif && connection == ConnectionState.CONNECTED)
            if (perms.notif) ActionButton("完成设置", onSetupDone, Modifier.fillMaxWidth())
        }
        ContextHelp("发起请求，等待家人同意并授权后就能看屏。家人允许本次操作后，你可以切换到操作模式。\n\n切换应用后协助继续，可从通知返回。")
    }
    if (confirmEnd) AssistDialog(title = "结束协助？", text = "双方将停止共享并清除标记。", confirm = "结束协助", danger = true,
        onConfirm = { AssistLink.endSession(); confirmEnd = false }, onDismiss = { confirmEnd = false })
}

@Preview(showBackground = true, widthDp = 320, fontScale = 1.5f)
@Composable
private fun PairCodePreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("输入配对码", fontSize = 22.sp, color = Ui.TextPrimary)
        DigitBoxes("123", Ui.PrimaryDark, showCursor = true)
        ActionButton("配对", {}, Modifier.fillMaxWidth(), enabled = false)
        NoticeBar("配对码不对，或者已经过期", tone = Tone.Danger)
    }
}

private fun openPerm(ctx: Context, item: String) {
    try {
        ctx.startActivity(Perms.intentFor(ctx, item))
    } catch (e: Exception) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:" + ctx.packageName).toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e2: Exception) {
            AppLog.e("perm", "无法打开设置页", e2)
        }
    }
}

fun reasonText(r: String): String = when (r) {
    Proto.R_LOCKED -> "屏幕已锁定，共享已暂停"
    Proto.R_SYSTEM -> "系统已停止共享，可重新授权继续"
    Proto.R_DENIED -> "对方取消了投屏授权"
    Proto.R_ROTATED -> "对方屏幕旋转，协助已中断"
    Proto.R_OFFLINE -> "连接中断，协助已结束"
    Proto.R_TIMEOUT, Proto.R_REQUEST_TIMEOUT -> "对方 60 秒内没有响应"
    Proto.R_CONSENT_TIMEOUT -> "90 秒内未完成屏幕共享授权"
    Proto.R_RECOVERY_TIMEOUT -> "视频连接中断，请检查网络后重新发起协助"
    Proto.R_RESUME_EXPIRED -> "共享暂停超过 5 分钟，请重新请求"
    Proto.R_PERMISSION -> "悬浮窗权限已关闭，请修复后重新请求"
    Proto.R_SERVICE -> "协助服务异常停止，请重新请求"
    Proto.R_INCOMPATIBLE -> "请双方升级并确认对方已准备好"
    Proto.R_BUSY -> "对方正在协助中，请稍后重试"
    Proto.R_DECLINED -> "对方现在不方便"
    Proto.R_PEER -> "对方结束了协助"
    Proto.R_ERROR -> "出错了，协助已结束"
    else -> "协助已结束"
}
