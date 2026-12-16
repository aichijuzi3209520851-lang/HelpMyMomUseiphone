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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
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
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.ConnectionState
import com.lcw.assist.session.Perms
import com.lcw.assist.session.Session
import com.lcw.assist.session.SessionTiming
import com.lcw.assist.session.WaitPhase
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.AnimatedDots
import com.lcw.assist.ui.AppUpdatePrompt
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ContextHelp
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.FestiveLantern
import com.lcw.assist.ui.FuDiamond
import com.lcw.assist.ui.GlyphButton
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.OnboardingScreen
import com.lcw.assist.ui.PaperRosette
import com.lcw.assist.ui.PeerHeader
import com.lcw.assist.ui.ReceiveControl
import com.lcw.assist.ui.SettingsScreen
import com.lcw.assist.ui.SetupSteps
import com.lcw.assist.ui.SpringFeedback
import com.lcw.assist.ui.StatusCard
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.Ui
import com.lcw.assist.ui.assistanceStatus
import com.lcw.assist.update.AppUpdates
import com.lcw.assist.util.AppLog
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var confirmExit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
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
    var setupActive by rememberSaveable { mutableStateOf(!AssistLink.prefs.paired) }
    val paired by AssistLink.paired.collectAsState()
    val profileRevision by AssistLink.profileRevision.collectAsState()
    LaunchedEffect(profileRevision) { role = AssistLink.prefs.role; onboarded = AssistLink.prefs.onboarded }
    val session by AssistLink.session.collectAsState()
    val peerName by AssistLink.peerName.collectAsState()

    AppUpdatePrompt(enabled = onboarded && !showSettings && (paired || role == null)) { showSettings = true }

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
        AlertDialog(onDismissRequest = {}, title = { Text("$peerName 想帮你看屏幕") },
            text = { Text("${AssistLink.sharingNotice}同意后还需要完成系统屏幕共享授权。", fontSize = 18.sp) },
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
    Box(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            if (canGoBack) {
                TopBar(
                    title = if (role == "controller") "帮助家人" else "请家人帮忙",
                    onBack = {
                        if (adding) adding = false else if (!paired) { AssistLink.prefs.role = null; role = null } else (ctx as? android.app.Activity)?.finish()
                    },
                    onSettings = { adding = false; showSettings = true },
                )
            }
            if (paired && !adding && session == Session.IDLE) FamilyBar(profileRevision) { adding = true }
            Box(Modifier.weight(1f)) {
                when {
                    adding && session == Session.IDLE -> if (AssistLink.isController) ClaimScreen { adding = false } else PairScreen { adding = false }
                    role == null -> RoleScreen(
                        onPick = { r ->
                            setupActive = true
                            AssistLink.prefs.role = r
                            role = r

                        },
                        onSettings = { adding = false; showSettings = true },
                    )
                    !paired -> if (AssistLink.isController) ClaimScreen()
                    else PairScreen()
                    AssistLink.isController -> ControllerHome(setup = setupActive, onSetupDone = { setupActive = false })
                    else -> HelpeeHome(setup = setupActive, onSetupDone = { setupActive = false })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 公共小件

/** 顶部返回栏。 */
@Composable
private fun TopBar(title: String, onBack: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack)
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            com.lcw.assist.ui.ToolIcon(
                com.lcw.assist.ui.ToolKind.Back,
                Ui.TextPrimary,
                Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            title,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = Ui.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        GlyphButton(com.lcw.assist.ui.Glyph.Settings, "设置", onSettings)
    }
}

/** 应用标志：珊瑚底 + 白圈 + 笔。 */
@Composable
private fun AppMark(mark: Dp = 96.dp) {
    // 和启动图标同一套视觉：珊瑚渐变圆 + 白色握手
    Box(
        Modifier
            .size(mark)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFFF7805A), Ui.Primary, Color(0xFFC13D1C)),
                    center = Offset(0.30f * 96f, 0.24f * 96f),
                    radius = 120f,
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(mark).padding(4.dp),
        )
    }
}

@Composable
private fun StepBubble(no: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(Ui.Primary),
            contentAlignment = Alignment.Center,
        ) { Text(no, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 15.sp, color = Ui.TextPrimary)
    }
}

// ---------------------------------------------------------------------- 选角色

@Composable
private fun RoleScreen(onPick: (String) -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            GlyphButton(com.lcw.assist.ui.Glyph.Settings, "设置", onSettings)
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                PaperRosette(88.dp)
                AppMark(56.dp)
            }
            Spacer(Modifier.height(12.dp))
            Text("远程协助", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        }
        Spacer(Modifier.height(28.dp))

        RoleCard(
            title = "帮助家人",
            sub = "看屏指点",
            primary = true,
            onClick = { onPick("controller") },
        ) {
            Canvas(Modifier.size(24.dp)) {
                val d = this.size
                drawLine(Color.White, Offset(d.width * 0.80f, d.height * 0.20f),
                    Offset(d.width * 0.20f, d.height * 0.80f), d.width * 0.16f, StrokeCap.Round)
                drawCircle(Color.White, d.width * 0.10f, Offset(d.width * 0.20f, d.height * 0.80f))
            }
        }
        Spacer(Modifier.height(14.dp))
        RoleCard(
            title = "请家人帮忙",
            sub = "共享我的屏幕",
            primary = false,
            onClick = { onPick("helpee") },
        ) {
            com.lcw.assist.ui.GlyphIcon(com.lcw.assist.ui.Glyph.Phone, Color.White, Modifier.size(28.dp))
        }
        Spacer(Modifier.height(22.dp))
        ContextHelp("两台手机都安装本应用。\n\n需要帮助的一方选择“请家人帮忙”，把配对码告诉家人；家人选择“帮助家人”，输入配对码。")
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun RoleCard(
    title: String,
    sub: String,
    primary: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val bg = if (primary) Ui.PrimaryDark else Ui.Secondary
    Card(
        Modifier
            .fillMaxWidth()
            .clip(Ui.CardShape)
            .clickable(onClick = onClick),
        shape = Ui.CardShape,
        colors = CardDefaults.cardColors(containerColor = bg),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(sub, fontSize = 14.sp, lineHeight = 20.sp, color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 4.dp))
            }
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { icon() }
        }
    }
}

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
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = { show = true }, enabled = !busy) {
            Text("我的家人（${people.size}）", fontSize = 17.sp, maxLines = 1)
        }
        TextButton(onClick = add, enabled = !busy) {
            Text("＋ 添加家人", fontSize = 17.sp, maxLines = 1)
        }
    }
    if (show) AlertDialog(onDismissRequest = { show = false },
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
                        TextButton(enabled = index != 0 && AssistLink.isController, onClick = { AssistLink.choose(person); show = false }) {
                            Text(if (index == 0) "当前 · $status" else status, maxLines = 1)
                        }
                        TextButton(onClick = { remove = person }) { Text("解除配对", color = Color(0xFFB42318), maxLines = 1) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text("完成") } })
    remove?.let { person ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("解除与${person.name}的配对？") },
            text = { Text("其余家人仍会保留。再次添加需要新的配对码。") },
            confirmButton = { TextButton(onClick = {
                if (person in AssistLink.prefs.family()) {
                    AssistLink.choose(person)
                    AssistLink.unpair {}
                }
                show = false
                remove = null
            }) { Text("确认解除", color = Color(0xFFB42318)) } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } })
    }
}

// ---------------------------------------------------------------------- 配对码小件

@Composable
private fun DigitBoxes(
    code: String,
    activeColor: Color,
    modifier: Modifier = Modifier,
    showCursor: Boolean = false,
    onTap: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(6) { i ->
            val ch = code.getOrNull(i)
            val active = showCursor && i == code.length && code.length < 6
            val border by animateColorAsState(if (ch != null || active) activeColor else Ui.Border, tween(180), label = "digitBorder")
            Box(
                Modifier
                    .weight(1f).heightIn(min = 62.dp)
                    .clip(Ui.ChipShape)
                    .background(Color.White)
                    .border(2.dp, border, Ui.ChipShape)
                    .let { m -> if (onTap != null) m.clickable { onTap() } else m }
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                if (ch != null) {
                    SpringFeedback(ch) { Text(ch.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ui.Ink) }
                } else if (active) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .height(30.dp)
                            .background(activeColor)
                    )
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
        FuDiamond(64.dp)
        Spacer(Modifier.height(20.dp))
        SetupSteps(controller = false, paired = false)
        Spacer(Modifier.height(20.dp))
        Text("告诉家人配对码", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("对方会看到本机名称：${AssistLink.prefs.deviceName}", fontSize = 14.sp, color = Ui.GoldLite)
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
                Text("等待输入 · ${remaining / 60}分${remaining % 60}秒", fontSize = 16.sp, color = Ui.GoldLite)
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
    val focusReq = remember { FocusRequester() }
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
        Modifier.fillMaxSize().verticalScroll(scroll)
            .padding(horizontal = 24.dp).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        SetupSteps(controller = true, paired = false)
        Spacer(Modifier.height(20.dp))
        Text("输入配对码", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("本机名称：${AssistLink.prefs.deviceName}", fontSize = 14.sp, color = Ui.GoldLite)
        Spacer(Modifier.height(26.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // 真实输入框铺满整行：长按任何位置都能呼出系统的粘贴菜单
            BasicTextField(
                value = code,
                onValueChange = { v -> code = v.filter { it.isDigit() }.take(6); err = null },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 30.sp, lineHeight = 70.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(70.dp)
                    .focusRequester(focusReq)
                    .semantics { contentDescription = "配对码输入框" },
            )
            DigitBoxes(code, Ui.Primary, showCursor = true, onTap = { focusReq.requestFocus() })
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
                shape = Ui.ChipShape,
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

/** 呼吸圆环：待命 = 珊瑚脉动；协助中 = 红色实心。 */
@Composable
private fun PulseMark(live: Boolean) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val p by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Restart),
        label = "p",
    )
    Canvas(Modifier.size(120.dp)) {
        val m = this.size.minDimension
        val c = if (live) Ui.Red else Ui.Primary
        if (!live) {
            repeat(3) { i ->
                val t = (p + i / 3f) % 1f
                drawCircle(
                    c.copy(alpha = (1f - t) * 0.30f),
                    radius = m / 2 * (0.35f + 0.65f * t),
                )
            }
            drawCircle(c, m * 0.18f)
        } else {
            drawCircle(c.copy(alpha = 0.16f), m * 0.48f)
            drawCircle(c.copy(alpha = 0.32f), m * 0.34f)
            drawCircle(c, m * 0.20f)
            drawCircle(Color.White, m * 0.07f)
        }
    }
}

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
        Button(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openPerm(ctx, "notif")
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("开启通知", fontSize = 20.sp) }
    }
}

@Composable
private fun SessionWait(timing: SessionTiming?) {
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
        if (visible && timing.phase != WaitPhase.PAUSED) CircularProgressIndicator(Modifier.size(24.dp))
        // 不设置 liveRegion，避免读屏每秒播报。
        Text("剩余 ${timing.remainingSeconds(now)} 秒", fontSize = 16.sp, color = Ui.TextSecondary)
    }
}

@Composable
private fun HelpeeHome(setup: Boolean, onSetupDone: () -> Unit) {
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PeerHeader(name, controller = false)
        StatusCard(assistanceStatus(session, connection, recovering, ready, false, name, issue))
        SessionWait(timing)
        when (session) {
            Session.REQUESTED -> {
                Text("请求来自 $name（${AssistLink.prefs.peerId?.takeLast(4)}）。仅共享时，家人可以看屏和标注；允许代操作后，家人可以点击、滑动、返回上一级或回到桌面。", color = Ui.TextSecondary)
                Text(AssistLink.sharingNotice, color = Ui.TextSecondary)
                ActionButton("仅共享屏幕（看屏与标注）", { ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_ACCEPT).putExtra("sid", AssistLink.sid)) }, Modifier.fillMaxWidth())
                if (perms.a11y && AssistAccessibilityService.current != null) {
                    Text("允许代操作后对方可以点击、滑动、返回或回桌面；本机会先回到桌面。请勿打开支付或密码页面。", color = Ui.TextSecondary)
                    ActionButton("共享并允许本次代操作", {
                        ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_ACCEPT)
                            .putExtra("sid", AssistLink.sid).putExtra("control", true))
                    }, Modifier.fillMaxWidth(), outlined = true)
                } else ActionButton(if (perms.a11y) "服务未连接，请重新开启无障碍" else "设置无障碍，允许代操作", { openPerm(ctx, "a11y") }, Modifier.fillMaxWidth(), outlined = true)
                ActionButton("暂不接受", { AssistLink.decline() }, Modifier.fillMaxWidth(), outlined = true)
            }
            Session.PAUSED -> ActionButton("继续共享", { ctx.startActivity(Intent(ctx, CaptureActivity::class.java).setAction(CaptureActivity.ACTION_RESUME).putExtra("sid", AssistLink.sid)) }, Modifier.fillMaxWidth())
            else -> Unit
        }
        if (session in listOf(Session.LIVE, Session.ACCEPTED, Session.PAUSED)) {
            ActionButton("结束协助", { AssistLink.endSession() }, Modifier.fillMaxWidth(), danger = true)
        } else if (session == Session.IDLE) {
            when {
                !perms.notif -> NotificationSetup(perms)
                !perms.overlay -> ActionButton("开启悬浮窗", { openPerm(ctx, "overlay") }, Modifier.fillMaxWidth())
                receiving && !perms.service -> ActionButton("重新启动接收", { AssistLink.setReceiving(true) }, Modifier.fillMaxWidth())
            }
        }
        if (session == Session.IDLE && receiving && perms.notif && perms.overlay && !perms.battery) {
            ActionButton("允许后台运行", { openPerm(ctx, "battery") }, Modifier.fillMaxWidth(), outlined = true)
            Text("关闭电池优化，降低切到相机、游戏等应用时协助被系统终止的概率。", color = Ui.TextSecondary)
        }
        if (session == Session.IDLE && !perms.a11y) {
            ActionButton("开启代操作权限（可选）", { openPerm(ctx, "a11y") }, Modifier.fillMaxWidth(), outlined = true)
            Text("在无障碍设置中开启「远程协助」。每次仍需你单独同意。", color = Ui.TextSecondary)
        }
        val control by AssistLink.control.collectAsState()
        if (control && session == Session.LIVE) ActionButton("收回操作权限，继续看屏", { AssistLink.revokeControl() }, Modifier.fillMaxWidth(), outlined = true)
        ReceiveControl(receiving) { AssistLink.setReceiving(it) }
        if (setup && session == Session.IDLE) {
            SetupSteps(false, true, perms.notif, perms.overlay, ready)
            if (perms.notif && perms.overlay) ActionButton("完成设置", onSetupDone, Modifier.fillMaxWidth())
        }
        if (session == Session.IDLE && reason != null) NoticeBar(reasonText(reason!!), tone = Tone.Info)
        ContextHelp("收到家人请求后，点击同意并完成系统共享授权。默认仅看屏，也可单独允许本次代操作。\n\n涉及密码或支付时，请先停止共享。")
    }
}

@Composable
private fun ControllerHome(setup: Boolean, onSetupDone: () -> Unit) {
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PeerHeader(name, controller = true) { FestiveLantern(online, 34.dp) }
        StatusCard(assistanceStatus(session, connection, recovering, unavailable == null, true, name, unavailable))
        NotificationSetup(perms)
        SessionWait(timing)
        when (session) {
            Session.IDLE -> {
                ActionButton("开始帮助", { AssistLink.request() }, Modifier.fillMaxWidth(), enabled = unavailable == null)
                if (reason != null) NoticeBar(reasonText(reason!!))
            }
            Session.REQUESTED, Session.ACCEPTED -> ActionButton("取消请求", { AssistLink.endSession() }, Modifier.fillMaxWidth(), outlined = true)
            Session.LIVE, Session.PAUSED -> {
                ActionButton("返回看屏", { ctx.startActivity(Intent(ctx, AssistActivity::class.java)) }, Modifier.fillMaxWidth())
                ActionButton("结束协助", { confirmEnd = true }, Modifier.fillMaxWidth(), outlined = true)
            }
        }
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
