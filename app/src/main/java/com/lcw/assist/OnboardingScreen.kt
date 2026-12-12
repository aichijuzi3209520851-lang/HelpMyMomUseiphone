package com.lcw.assist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.SpringFeedback

/** 先讲清用途，再由所选角色的首页逐项引导必要配置。 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        SpringFeedback(Unit) { Text("家人看得到，就更好讲清楚", fontSize = 30.sp, fontWeight = FontWeight.Bold) }
        Text("双方安装后配对。需要帮助的人同意并完成系统授权，家人就能看到屏幕，画圈、画箭头和指示点。", fontSize = 20.sp)
        Text("手机仍由你自己操作。你可以随时结束共享。涉及密码、支付等内容时，请先结束协助。", fontSize = 18.sp)
        Text("下一步选择身份。配对后按照页面提示开启通知；需要被帮助的一方还需开启悬浮窗。", fontSize = 18.sp)
        ActionButton("开始设置", onDone, Modifier.fillMaxWidth())
    }
}
