package com.lcw.assist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.ContextHelp
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphIcon
import com.lcw.assist.ui.SpringFeedback
import com.lcw.assist.ui.Ui

/** 先讲清用途，再由所选角色的首页逐项引导必要配置。 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Ui.Bg).systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SpringFeedback(Unit) {
            Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                GlyphIcon(Glyph.Phone, Ui.PrimaryDark, Modifier.size(76.dp))
                GlyphIcon(Glyph.AssistLink, Ui.Secondary, Modifier.size(36.dp))
                GlyphIcon(Glyph.Phone, Ui.Secondary, Modifier.size(76.dp))
            }
        }
        Text("一起看屏，轻松帮忙", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("家人看着你的屏幕，画圈指路。", fontSize = 18.sp, color = Ui.TextSecondary)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(Glyph.Shield to "每次共享，都需你同意", Glyph.Person to "可单独允许家人代操作", Glyph.Cross to "随时可以停止共享").forEach { (icon, label) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlyphIcon(icon, Ui.PrimaryDark, Modifier.size(24.dp))
                    Text(label, fontSize = 18.sp, color = Ui.TextPrimary)
                }
            }
        }
        ActionButton("开始设置", onDone, Modifier.fillMaxWidth())
        ContextHelp("两台手机配对后，由需要帮助的一方授权共享屏幕。家人可以画圈、画箭头指示位置，不能代替你点击或输入。\n\n涉及密码或支付时，请先停止共享。", "了解更多")
    }
}
