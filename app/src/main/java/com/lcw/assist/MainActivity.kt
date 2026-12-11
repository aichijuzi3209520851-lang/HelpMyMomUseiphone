package com.lcw.assist

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.imePadding
import com.lcw.assist.ui.AnimatedDots
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ProgressRing
import com.lcw.assist.ui.SectionTitle
import com.lcw.assist.ui.StatusPill
import com.lcw.assist.ui.Ui
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var confirmExit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 返回键：已选角色时退回角色选择；被协助端在协助中按返回则提示
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (Link.prefs.role != null && !Link.prefs.paired) {
                    if (Link.session.value == Session.LIVE && Link.isHelpee) {
                        Link.emitToast("协助中，屏幕右边的 ✕ 可以结束")
                    } else {
                        Link.prefs.role = null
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
        if (Link.isHelpee && Link.prefs.paired && Link.prefs.receiveEnabled) LinkService.start(this)
        Link.acquire()
    }

    override fun onStop() {
        super.onStop()
        Link.release()
    }
}

@Composable
private fun cardColors() = CardDefaults.cardColors(containerColor = Ui.Card)

@Composable
fun Root() {
    val ctx = LocalContext.current
    var onboarded by remember { mutableStateOf(Link.prefs.onboarded) }
    var role by remember { mutableStateOf(Link.prefs.role) }
    var showSettings by remember { mutableStateOf(false) }
    val paired by Link.paired.collectAsState()
    val session by Link.session.collectAsState()
    var tip by remember { mutableStateOf<String?>(null) }

    // 配对完成后立刻拉起常驻前台服务：之后对方随时能发起协助，不依赖本页面开着
    LaunchedEffect(role, paired) {
        if (role == "helpee" && paired && Link.prefs.receiveEnabled) LinkService.start(ctx)
    }
    LaunchedEffect(Unit) { Link.toast.collect { tip = it } }
    LaunchedEffect(tip) {
        if (tip != null) {
            delay(2600)
            tip = null
        }
    }
    LaunchedEffect(session) {
        if (session == Session.LIVE && Link.isController) {
            ctx.startActivity(Intent(ctx, AssistActivity::class.java))
        }
    }

    // 首次启动（或设置里点了「重看新手引导」）先走引导，引导里自带跳过
    if (!onboarded) {
        OnboardingScreen {
            Link.prefs.onboarded = true
            onboarded = true
        }
        return
    }

    if (showSettings) {
        SettingsScreen(
            onBack = { showSettings = false },
            onReplayGuide = {
                showSettings = false
                Link.prefs.onboarded = false
                onboarded = false
            },
        )
        return
    }

    val canGoBack = role != null
    Box(
        Modifier
            .fillMaxSize()
            .background(Ui.Bg)
            .systemBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            if (canGoBack) {
                TopBar(
                    title = if (role == "controller") "我去帮助对方" else "我需要对方帮助",
                    onBack = {
                        if (!paired) { Link.prefs.role = null; role = null } else (ctx as? android.app.Activity)?.finish()
                    },
                    onSettings = { showSettings = true },
                )
            }
            Box(Modifier.weight(1f)) {
                when {
                    role == null -> RoleScreen(
                        onPick = { r ->
                            Link.prefs.role = r
                            role = r

                        },
                        onSettings = { showSettings = true },
                    )
                    !paired -> if (Link.isController) ClaimScreen { showSettings = true }
                    else PairScreen { showSettings = true }
                    Link.isController -> ControllerHome(onSettings = { showSettings = true })
                    else -> HelpeeHome(onSettings = { showSettings = true })
                }
            }
        }
        val t = tip
        if (t != null) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 36.dp)
                    .background(Color(0xEE23201C), RoundedCornerShape(22.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) { Text(t, color = Color.White, fontSize = 15.sp) }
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
                .size(42.dp)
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
        // 设置入口常驻右上角：原来藏在页面底部的「服务器设置」，多数人找不到
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .clickable(onClick = onSettings)
                .semantics { contentDescription = "设置" },
            contentAlignment = Alignment.Center,
        ) {
            com.lcw.assist.ui.GlyphIcon(
                com.lcw.assist.ui.Glyph.Server,
                Ui.TextSecondary,
                Modifier.size(21.dp),
            )
        }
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
        ) { Text(no, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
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
        // 顶部只有设置入口：服务器地址不再藏在页面底部的折叠块里
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                com.lcw.assist.ui.GlyphIcon(com.lcw.assist.ui.Glyph.Server, Ui.TextSecondary, Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("设置", fontSize = 14.sp, color = Ui.TextSecondary)
            }
        }
        Spacer(Modifier.height(20.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AppMark()
            Spacer(Modifier.height(16.dp))
            Text("远程协助", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text("帮家里人在手机上画圈、指点操作", fontSize = 15.sp, color = Ui.TextSecondary)
        }
        Spacer(Modifier.height(32.dp))
        com.lcw.assist.ui.SectionHeader("选一个角色", hint = "两边都装，一边选一个")
        RoleCard(
            title = "我去帮助对方",
            sub = "看对方的屏幕，画圈指点",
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
            title = "我需要对方帮助",
            sub = "让对方看到我的屏幕",
            primary = false,
            onClick = { onPick("helpee") },
        ) {
            Canvas(Modifier.size(24.dp)) {
                val d = this.size
                drawCircle(Color.White, d.minDimension * 0.34f, center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(d.width * 0.12f))
                drawCircle(Color.White, d.minDimension * 0.10f)
            }
        }
        Spacer(Modifier.height(22.dp))
        // 服务器与配对管理收进「设置」，这里只留一个指路牌
        com.lcw.assist.ui.NoticeBar(
            "服务器地址、配对、导出日志都在「设置」里",
            tone = com.lcw.assist.ui.Tone.Info,
            action = "去设置",
            onAction = onSettings,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "v" + BuildConfig.VERSION_NAME + " · 画面与笔迹只经过自己的服务器",
            fontSize = 12.sp,
            color = Ui.TextTertiary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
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
    val bg = if (primary) Ui.Primary else Ui.Secondary
    Card(
        Modifier
            .fillMaxWidth()
            .clip(Ui.CardShape)
            .clickable(onClick = onClick),
        shape = Ui.CardShape,
        colors = CardDefaults.cardColors(containerColor = bg),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(sub, fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 4.dp))
            }
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { icon() }
        }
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
    val cursor = rememberInfiniteTransition(label = "cursor")
    val blink by cursor.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "blink",
    )
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(6) { i ->
            val ch = code.getOrNull(i)
            val active = showCursor && i == code.length && code.length < 6
            Box(
                Modifier
                    .size(46.dp, 62.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .border(
                        2.dp,
                        when {
                            ch != null -> activeColor
                            active -> activeColor.copy(alpha = 0.6f)
                            else -> Ui.Border
                        },
                        RoundedCornerShape(14.dp),
                    )
                    .let { m -> if (onTap != null) m.clickable { onTap() } else m }
                    .semantics { contentDescription = "第${i + 1}位配对码" },
                contentAlignment = Alignment.Center,
            ) {
                if (ch != null) {
                    Text(ch.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                } else if (active) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .height(30.dp)
                            .background(activeColor.copy(alpha = blink))
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 配对（被协助端出示）

@Composable
private fun PairScreen(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(retry) {
        code = ""
        err = null
        Link.pair(
            onCode = { c, _ -> code = c },
            onDone = {},
            onError = { m -> err = m },
        )
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(52.dp))
        Text("把这 6 个数字告诉对方", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Spacer(Modifier.height(26.dp))
        Card(shape = Ui.CardShape, colors = cardColors(), border = BorderStroke(1.dp, Ui.Border)) {
            Column(
                Modifier.padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DigitBoxes(code, Ui.Primary)
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "对方在自己的手机上打开“远程协助”，选“我去帮助对方”，输入这 6 个数字。",
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
            color = Ui.TextSecondary,
            lineHeight = 24.sp,
        )
        Spacer(Modifier.height(28.dp))
        val e = err
        if (e != null) {
            Text("出错了：$e", color = Ui.Red, fontSize = 16.sp)
            Spacer(Modifier.height(14.dp))
            Button(onClick = { retry++ }, shape = Ui.ChipShape) { Text("重新获取", fontSize = 17.sp) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedDots()
                Spacer(Modifier.width(10.dp))
                Text("正在等待对方输入…", fontSize = 16.sp, color = Ui.Primary)
            }
            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("pair", code))
                    Link.emitToast("已复制，可以直接发给对方")
                },
                enabled = code.length == 6,
                shape = Ui.ChipShape,
            ) { Text("复制配对码", fontSize = 15.sp) }
        }
    }
}

// ---------------------------------------------------------------------- 配对（协助端输入）

@Composable
private fun ClaimScreen(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focusReq = remember { FocusRequester() }

    fun submit() {
        if (busy || code.length != 6) return
        busy = true
        Link.claim(
            code,
            onDone = { busy = false },
            onError = { m ->
                busy = false
                err = if (m.contains("404")) "配对码不对，或者已经过期" else "配对失败：$m"
            },
        )
    }

    // 输满 6 位自动开始配对；错了改一位重试即可
    LaunchedEffect(code) { if (code.length == 6) submit() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(52.dp))
        Text("输入对方手机上的 6 位数字", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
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
            "数字在对方手机“远程协助”首页显示；输满 6 位会自动配对",
            fontSize = 13.sp,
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
            ) { Text("从剪贴板粘贴", fontSize = 15.sp) }
        }
        val e = err
        if (e != null) {
            Spacer(Modifier.height(10.dp))
            Text(e, color = Ui.Red, fontSize = 15.sp)
        }
        Spacer(Modifier.height(26.dp))
        Button(
            onClick = { submit() },
            enabled = code.length == 6 && !busy,
            shape = Ui.ChipShape,
            colors = ButtonDefaults.buttonColors(containerColor = Ui.Primary),
            modifier = Modifier.fillMaxWidth().height(60.dp),
        ) { Text(if (busy) "正在配对…" else "配对", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(18.dp))
        com.lcw.assist.ui.NoticeBar(
            "配对前确认两台手机填的是同一个服务器地址",
            tone = com.lcw.assist.ui.Tone.Warn,
            action = "去设置",
            onAction = onSettings,
        )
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
private fun HelpeeHome(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val connected by Link.connected.collectAsState()
    val peerOnline by Link.peerOnline.collectAsState()
    val peer by Link.peerName.collectAsState()
    val session by Link.session.collectAsState()
    var perms by remember { mutableStateOf(Perms.snapshot(ctx)) }
    var confirmUnpair by remember { mutableStateOf(false) }
    var helpItem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            perms = Perms.snapshot(ctx)
            delay(1000)
        }
    }
    val hasNotifPerm = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { perms = Perms.snapshot(ctx) }
    val live = session == Session.LIVE
    val checks = listOf(perms.overlay, perms.notif, perms.battery, perms.service)
    val done = checks.count { it }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            StatusPill(
                if (connected) "已连接服务器" else "正在连接…",
                connected,
            )
        }
        Card(shape = Ui.CardShape, colors = cardColors(), border = BorderStroke(1.dp, Ui.Border)) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PulseMark(live)
                Spacer(Modifier.height(18.dp))
                Text(
                    if (live) "对方正在帮你" else "等待对方发起协助",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ui.TextPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (live) "屏幕上彩色的标记是对方画的。想结束就点屏幕右边的 ✕。"
                    else "什么都不用做。对方联系你时，这里会弹出提示。",
                    fontSize = 16.sp,
                    color = Ui.TextSecondary,
                    textAlign = TextAlign.Center,
                    lineHeight = 24.sp,
                )
                if (peer.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "对方：$peer" + (if (peerOnline) "（在线）" else "（离线）"),
                        fontSize = 14.sp,
                        color = if (peerOnline) Ui.Green else Ui.Amber,
                    )
                }
                if (!live) {
                    Spacer(Modifier.height(18.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ui.Border))
                    Spacer(Modifier.height(16.dp))
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("到时候这样做：", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                        StepBubble("1", "点提示里的「同意」")
                        StepBubble("2", "再点弹出框里的「开始」")
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("手机体检", Modifier.weight(1f))
            ProgressRing(done, checks.size)
        }
        PermRow("悬浮窗", "在屏幕上显示对方画的标记", perms.overlay) { helpItem = "overlay" }
        PermRow("通知", "对方发起协助时弹出提示", perms.notif) {
            if (!hasNotifPerm) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else helpItem = "notif"
        }
        PermRow("后台高耗电", "防止系统把协助关掉", perms.battery) { helpItem = "battery" }
        PermRow("常驻服务", "保持与对方的连接", perms.service) {
            if (perms.service) LinkService.stop(ctx) else LinkService.start(ctx)
        }
        PermRow("无障碍", "以后对方可以直接帮你点屏幕", perms.a11y, tag = "以后用到") { helpItem = "a11y" }
        Card(
            shape = Ui.CardShape,
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6E8)),
            border = BorderStroke(1.dp, Color(0xFFF2E3C4)),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("还要在系统设置里做两件事", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                if (isMiui()) {
                    StepBubble("1", "设置 › 应用设置 › 应用管理 › 远程协助 › 打开「自启动」")
                    StepBubble("2", "同页 › 省电策略 › 选「无限制」")
                } else {
                    StepBubble("1", "设置 › 应用与权限 › 权限管理 › 权限 › 自启动 › 打开“远程协助”")
                    StepBubble("2", "打开多任务界面，下拉本应用的卡片，点右上角的小锁")
                }
                Text(
                    "手机自动锁屏时间建议改成 5 分钟，并且不要设锁屏密码。",
                    fontSize = 13.sp,
                    color = Ui.TextSecondary,
                )
            }
        }
        // 原来这里是「导出日志 / 解除配对」两个平级按钮，占了首屏尾部却没回答
        // "下一步该干什么"。改成一行可点的设置入口，具体操作收进设置页。
        com.lcw.assist.ui.AssistCard(padding = 6.dp) {
            com.lcw.assist.ui.SettingRow(
                glyph = com.lcw.assist.ui.Glyph.Server,
                title = "设置",
                subtitle = "服务器、配对、导出日志、关于",
                tint = Ui.Secondary,
                onClick = onSettings,
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    helpItem?.let { item ->
        val (why, steps) = permHelp(item)
        AssistDialog(
            title = "开启「${Perms.label(item)}」",
            text = why,
            confirm = "去设置",
            onConfirm = { openPerm(ctx, item) },
            onDismiss = { helpItem = null },
            extra = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    steps.forEachIndexed { i, s -> StepBubble("${i + 1}", s) }
                }
            },
        )
    }

    if (confirmUnpair) {
        AssistDialog(
            title = "解除配对？",
            text = "解除后对方无法再发起协助，需要重新输入 6 位数字配对。",
            confirm = "解除配对",
            danger = true,
            onConfirm = { Link.unpair {} },
            onDismiss = { confirmUnpair = false },
        )
    }
}

@Composable
private fun PermRow(title: String, desc: String, ok: Boolean, tag: String? = null, onFix: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Ui.CardShape,
        colors = cardColors(),
        border = BorderStroke(1.dp, Ui.Border),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                    if (tag != null) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Ui.PrimaryBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text(tag, fontSize = 11.sp, color = Ui.Primary, fontWeight = FontWeight.Bold) }
                    }
                }
                Text(desc, fontSize = 13.sp, color = Ui.TextSecondary, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(12.dp))
            if (ok) {
                StatusPill("已开启", true)
            } else {
                Button(
                    onClick = onFix,
                    shape = Ui.ChipShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Ui.Primary),
                ) { Text("去开启", fontSize = 15.sp) }
            }
        }
    }
}

// ---------------------------------------------------------------------- 协助端首页

@Composable
private fun FlowSteps(session: Session) {
    val current = when (session) {
        Session.IDLE -> 0
        Session.REQUESTED -> 1
        Session.ACCEPTED -> 1
        Session.LIVE, Session.PAUSED -> 2
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StepPill("1", "发起", current > 0 || session != Session.IDLE, current == 0 && session != Session.IDLE, Modifier.weight(1f))
        StepPill("2", "对方同意", current > 1, current == 1, Modifier.weight(1f))
        StepPill("3", "协助中", current > 2, current == 2, Modifier.weight(1f))
    }
}

@Composable
private fun StepPill(no: String, label: String, done: Boolean, current: Boolean, modifier: Modifier = Modifier) {
    val bg = when {
        current -> Ui.Primary
        done -> Ui.PrimaryBg
        else -> Color(0xFFF0EBE3)
    }
    val fg = when {
        current -> Color.White
        done -> Ui.Primary
        else -> Ui.TextTertiary
    }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            "$no · $label",
            fontSize = 13.sp,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
            color = fg,
        )
    }
}

@Composable
private fun ControllerHome(onSettings: () -> Unit) {
    val connected by Link.connected.collectAsState()
    val online by Link.peerOnline.collectAsState()
    val peer by Link.peerName.collectAsState()
    val session by Link.session.collectAsState()
    val perms by Link.perms.collectAsState()
    val reason by Link.endedReason.collectAsState()
    var confirmUnpair by remember { mutableStateOf(false) }
    val p = perms
    val peerDone = if (p == null) 0 else listOf(p.overlay, p.notif, p.battery).count { it }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            StatusPill(if (connected) "已连接服务器" else "正在连接…", connected)
        }
        Card(shape = Ui.CardShape, colors = cardColors(), border = BorderStroke(1.dp, Ui.Border)) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Ui.Primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (peer.isNotEmpty()) peer.take(1) else "?",
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "对方：${peer.ifEmpty { "未命名" }}",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Ui.TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        StatusPill(
                            when {
                                !connected -> "连接中"
                                online -> "在线"
                                else -> "离线"
                            },
                            connected && online,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                FlowSteps(session)
                Spacer(Modifier.height(16.dp))
                when (session) {
                    Session.IDLE -> {
                        Button(
                            onClick = { Link.request() },
                            enabled = connected && online,
                            shape = Ui.ChipShape,
                            colors = ButtonDefaults.buttonColors(containerColor = Ui.Primary),
                            modifier = Modifier.fillMaxWidth().height(64.dp),
                        ) { Text("请求协助", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (connected && online) "对方会收到提示，点「同意」和「开始」即可"
                            else "对方不在线时无法发起",
                            fontSize = 13.sp,
                            color = Ui.TextTertiary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Session.REQUESTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Ui.Primary)
                        Spacer(Modifier.width(10.dp))
                        Text("等待对方同意…（60 秒）", fontSize = 16.sp, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { Link.endSession() }, shape = Ui.ChipShape) { Text("取消") }
                    }
                    Session.PAUSED -> { Text("对方共享已暂停，等待解锁后重新授权", fontSize = 18.sp); OutlinedButton(onClick = { Link.endSession() }) { Text("结束协助") } }
                    Session.ACCEPTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Ui.Primary)
                        Spacer(Modifier.width(10.dp))
                        Text("对方已同意，正在等对方点「开始」…", fontSize = 16.sp)
                    }
                    Session.LIVE -> StatusPill("协助中", true)
                }
                val r = reason
                if (r != null && session == Session.IDLE) {
                    Spacer(Modifier.height(14.dp))
                    Card(
                        shape = Ui.ChipShape,
                        colors = CardDefaults.cardColors(containerColor = Ui.RedBg),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                reasonText(r),
                                color = Ui.Red,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { Link.dismissEnded() }) { Text("知道了", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("对方手机准备度", Modifier.weight(1f))
            if (p != null) ProgressRing(peerDone, 3)
        }
        if (p == null) {
            Card(shape = Ui.CardShape, colors = cardColors(), border = BorderStroke(1.dp, Ui.Border)) {
                Text(
                    "等待对方上报…",
                    fontSize = 14.sp,
                    color = Ui.TextTertiary,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        } else {
            PeerPermRow("悬浮窗", p.overlay) { Link.sendPermFix("overlay") }
            PeerPermRow("通知", p.notif) { Link.sendPermFix("notif") }
            PeerPermRow("后台高耗电", p.battery) { Link.sendPermFix("battery") }
            PeerPermRow("无障碍", p.a11y, tag = "以后用到") { Link.sendPermFix("a11y") }
        }
        com.lcw.assist.ui.AssistCard(padding = 6.dp) {
            com.lcw.assist.ui.SettingRow(
                glyph = com.lcw.assist.ui.Glyph.Server,
                title = "设置",
                subtitle = "服务器、配对、导出日志、关于",
                tint = Ui.Secondary,
                onClick = onSettings,
            )
        }
    }

    if (confirmUnpair) {
        AssistDialog(
            title = "解除配对？",
            text = "解除后需要对方重新打开 App 获取 6 位数字。",
            confirm = "解除配对",
            danger = true,
            onConfirm = { Link.unpair {} },
            onDismiss = { confirmUnpair = false },
        )
    }
}

@Composable
private fun PeerPermRow(title: String, ok: Boolean, tag: String? = null, onFix: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Ui.CardShape,
        colors = cardColors(),
        border = BorderStroke(1.dp, Ui.Border),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, color = Ui.TextPrimary)
                if (tag != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Ui.PrimaryBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) { Text(tag, fontSize = 11.sp, color = Ui.Primary, fontWeight = FontWeight.Bold) }
                }
            }
            if (ok) {
                StatusPill("已开启", true)
            } else {
                Text("未开启", color = Ui.Red, fontSize = 14.sp)
                Spacer(Modifier.width(10.dp))
                OutlinedButton(onClick = onFix, shape = Ui.ChipShape) { Text("引导开启", fontSize = 14.sp) }
            }
        }
    }
}

// ---------------------------------------------------------------------- 工具

/** 当前是不是小米系 ROM（HyperOS/MIUI）：红米 K60 / K100 Pro Max 都按它的设置路径给提示。 */
private fun isMiui(): Boolean {
    val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return m.contains("xiaomi") || m.contains("redmi")
}

/** 权限帮助文案：先说为什么，再给当前 ROM 的具体路径。 */
private fun permHelp(item: String): Pair<String, List<String>> = when (item) {
    "overlay" -> if (isMiui())
        "没有悬浮窗权限，画的标记会显示不出来。" to listOf(
            "设置 › 应用设置 › 应用管理 › 远程协助",
            "点「其他权限」",
            "打开「显示悬浮窗」",
        )
    else
        "没有悬浮窗权限，画的标记会显示不出来。" to listOf(
            "设置 › 应用与权限 › 权限管理",
            "找到「远程协助」",
            "打开「悬浮窗」",
        )
    "battery" -> if (isMiui())
        "被省电策略拦截时，协助会中途断开。" to listOf(
            "设置 › 应用设置 › 应用管理 › 远程协助",
            "点「省电策略」",
            "选「无限制」",
        )
    else
        "被后台清理拦截时，协助会中途断开。" to listOf(
            "设置 › 电池 › 后台耗电管理",
            "找到「远程协助」",
            "允许后台高耗电",
        )
    "notif" -> "看不到提示，就不知道对方发起了协助。" to listOf(
        "系统设置 › 应用 › 远程协助 › 通知",
        "允许通知",
    )
    "a11y" -> "开启后（第二期）对方才能直接帮你点屏幕。" to if (isMiui()) listOf(
        "设置 › 更多设置 › 无障碍",
        "已下载的应用 › 远程协助",
        "开启开关",
    ) else listOf(
        "设置 › 快捷与辅助 › 无障碍",
        "已下载的应用 › 远程协助",
        "开启开关",
    )
    else -> "" to emptyList()
}

private fun openPerm(ctx: Context, item: String) {
    try {
        ctx.startActivity(Perms.intentFor(ctx, item))
    } catch (e: Exception) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e2: Exception) {
            Logx.e("perm", "无法打开设置页", e2)
        }
    }
}

fun reasonText(r: String): String = when (r) {
    Proto.R_LOCKED -> "屏幕已锁定，协助已结束"
    Proto.R_DENIED -> "对方取消了投屏授权"
    Proto.R_ROTATED -> "对方屏幕旋转，协助已中断"
    Proto.R_OFFLINE -> "连接中断，协助已结束"
    Proto.R_TIMEOUT -> "对方 60 秒内没有响应"
    Proto.R_DECLINED -> "对方现在不方便"
    Proto.R_PEER -> "对方结束了协助"
    Proto.R_ERROR -> "出错了，协助已结束"
    else -> "协助已结束"
}
