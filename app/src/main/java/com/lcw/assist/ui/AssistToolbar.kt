package com.lcw.assist.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class DrawTool(val id: String, val label: String, val icon: ToolKind)
val drawTools = listOf(
    DrawTool("pen", "画笔", ToolKind.Pen), DrawTool("circle", "圆圈", ToolKind.Circle),
    DrawTool("arrow", "箭头", ToolKind.Arrow), DrawTool("tap", "指示点", ToolKind.Tap),
)

/** 按真实测量宽度选择最多两行；当前工具、撤销、更多永远保留。 */
fun visibleToolbarItems(widths: Map<String, Int>, available: Int, gap: Int, current: String): List<String> {
    val order = drawTools.map { it.id } + listOf("color", "clear", "undo", "more")
    val visible = order.toMutableList()
    fun rows(): Int {
        var count = 1; var used = 0
        for (id in visible) {
            val w = widths.getValue(id)
            if (used > 0 && used + gap + w > available) { count++; used = 0 }
            used += (if (used == 0) 0 else gap) + w
        }
        return count
    }
    val removal = listOf("color", "clear") + drawTools.map { it.id }.reversed().filter { it != current }
    for (id in removal) { if (rows() <= 2) break; visible.remove(id) }
    return visible
}

@Composable
private fun ToolbarButton(label: String, icon: ToolKind?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else if (selected) 1.06f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 550f), label = "toolSelection")
    val bg by animateColorAsState(if (selected) Ui.PrimaryDark else Ui.DockChip, label = "toolBackground")
    Column(Modifier.heightIn(min = 56.dp).widthIn(min = 48.dp).clip(Ui.ChipShape)
        .background(bg).clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
        .semantics { this.selected = selected }
        .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) ToolIcon(icon, if (enabled) Color.White else Color.LightGray,
            Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale })
        Text(label, color = if (enabled) Color.White else Color.LightGray, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun PriorityToolbar(
    current: String, persist: Boolean, canDraw: Boolean, canUndo: Boolean,
    onTool: (String) -> Unit, onUndo: () -> Unit, onClear: () -> Unit, onMore: () -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gap = 8.dp.roundToPx()
        val items = drawTools.map { it.id } + listOf("color", "clear", "undo", "more")
        val measured = items.associateWith { id ->
            subcompose(id) {
                val tool = drawTools.firstOrNull { it.id == id }
                when {
                    tool != null -> ToolbarButton(tool.label, tool.icon, current == id, canDraw) { onTool(id) }
                    id == "undo" -> ToolbarButton("撤销", ToolKind.Undo, false, canDraw && canUndo, onUndo)
                    id == "clear" -> ToolbarButton("清除", ToolKind.Clear, false, canDraw && canUndo, onClear)
                    id == "color" -> ToolbarButton("颜色", null, false, canDraw, onMore)
                    else -> ToolbarButton(if (persist) "更多 · 常驻开" else "更多", null, false, true, onMore)
                }
            }.single().measure(Constraints(maxWidth = constraints.maxWidth))
        }
        val visible = visibleToolbarItems(measured.mapValues { it.value.width }, constraints.maxWidth, gap, current)
        var x = 0; var y = 0; var rowHeight = 0
        val positions = visible.map { id ->
            val p = measured.getValue(id)
            if (x > 0 && x + p.width > constraints.maxWidth) { x = 0; y += rowHeight + gap; rowHeight = 0 }
            val position = Triple(id, x, y)
            x += p.width + gap; rowHeight = maxOf(rowHeight, p.height)
            position
        }
        layout(constraints.maxWidth, y + rowHeight) {
            positions.forEach { (id, px, py) -> measured.getValue(id).placeRelative(px, py) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolOptions(
    tool: String, color: String, persist: Boolean, quality: String, auto: Boolean, canDraw: Boolean,
    diagnostics: String,
    onTool: (String) -> Unit, onColor: (String) -> Unit, onPersist: (Boolean) -> Unit,
    onQuality: (String, Boolean) -> Unit, onClear: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("协助工具", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        if (!canDraw) NoticeBar("共享画面尚未就绪，恢复后才能继续标注。", tone = Tone.Warn)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            drawTools.forEach { item -> ToolbarButton(item.label, item.icon, tool == item.id, canDraw) { onTool(item.id) } }
        }
        Text("标记颜色", fontSize = 18.sp, color = Ui.TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("red" to Ui.InkRed, "yellow" to Ui.InkYellow).forEach { (id, tint) ->
                val name = if (id == "red") "红色" else "黄色"
                Column(Modifier.widthIn(min = 64.dp).selectable(color == id, enabled = canDraw, role = Role.RadioButton, onClick = { onColor(id) }), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(tint).border(if (color == id) 3.dp else 1.dp, Ui.TextPrimary, CircleShape), contentAlignment = Alignment.Center) {
                        if (color == id) GlyphIcon(Glyph.Check, Color.Black, Modifier.size(22.dp))
                    }
                    Text(name, fontSize = 16.sp, color = Ui.TextPrimary)
                }
            }
        }
        ReceiveOption(persist, canDraw, onPersist)
        Text("画质", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        listOf(Triple("自动", "good", true), Triple("高清", "good", false), Triple("均衡", "mid", false), Triple("流畅", "bad", false)).forEach { (label, value, automatic) ->
            val chosen = if (automatic) auto else !auto && quality == value
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(chosen, role = Role.RadioButton, onClick = { onQuality(value, automatic) }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, onClick = null)
                Text(label, fontSize = 18.sp, color = Ui.TextPrimary, modifier = Modifier.padding(start = 12.dp))
            }
        }
        ActionButton("清除所有标记", onClear, Modifier.fillMaxWidth(), enabled = canDraw, outlined = true)
        ExpandableSection("网络诊断", "当前画质：${if (auto) "自动" else when (quality) { "good" -> "高清"; "mid" -> "均衡"; else -> "流畅" }}") {
            Text(diagnostics, fontSize = 14.sp, color = Ui.TextSecondary)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ReceiveOption(persist: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("标记常驻", fontSize = 20.sp, color = Ui.TextPrimary)
            Text("关闭后，已完成标记约 3 秒后消失", fontSize = 14.sp, color = Ui.TextSecondary)
        }
        Switch(persist, onChange, enabled = enabled, modifier = Modifier.semantics { stateDescription = if (persist) "标记常驻已开启" else "标记常驻已关闭" })
    }
}

@Preview(widthDp = 320, fontScale = 1.5f)
@Preview(widthDp = 600)
@Composable
private fun ToolbarPreview() = AssistTheme {
    Column(Modifier.background(Ui.LiveBg).padding(8.dp)) {
        Text("连接正常", color = Color.White, fontSize = 18.sp)
        Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) { Text("对方屏幕内容区域", color = Color.White, fontSize = 18.sp) }
        PriorityToolbar("pen", false, true, true, {}, {}, {}, {})
    }
}
