package com.lcw.assist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UiComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun toolbarRetainsEssentialActionsAcrossWidthsAndFontScales() {
        var width by mutableIntStateOf(320)
        var scale by mutableFloatStateOf(1f)
        var opened by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                AssistTheme { Column(Modifier.requiredWidth(width.dp).background(Ui.LiveBg).padding(8.dp)) {
                    PriorityToolbar("tap", false, true, true, {}, {}, {}, { opened = true })
                } }
            }
        }
        for (w in listOf(320, 360, 600)) for (font in listOf(1f, 1.5f, 2f)) {
            compose.runOnIdle { width = w; scale = font; opened = false }
            compose.onNodeWithText("指示点").assertIsDisplayed()
            compose.onNodeWithText("撤销").assertIsDisplayed()
            compose.onNodeWithText("更多").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(opened) }
        }
    }

    @Test fun copyFeedbackOnlyFollowsSuccessfulWriteAndCanRetry() {
        var fail = true
        compose.setContent { AssistTheme { CopyDoneButton("复制配对码") { if (fail) throw IllegalStateException("test") } } }
        compose.onNodeWithText("复制配对码").performClick()
        compose.onNodeWithText("复制失败，请重试").assertIsDisplayed()
        compose.onNodeWithText("✓ 已复制").assertDoesNotExist()
        compose.runOnIdle { fail = false }
        compose.onNodeWithText("复制配对码").performClick()
        compose.onNodeWithText("✓ 已复制").assertIsDisplayed()
        compose.onNodeWithText("复制失败，请重试").assertDoesNotExist()
    }

    @Test fun collapsedDetailsHaveExplicitToggleAndDoNotHideErrors() {
        compose.setContent { AssistTheme { Column {
            NoticeBar("解除未完成，可重试", tone = Tone.Danger)
            ExpandableSection("高级设置", "服务器和配对") { Text("服务器地址", fontSize = 18.sp) }
        } } }
        compose.onNodeWithText("服务器地址").assertDoesNotExist()
        compose.onNodeWithText("高级设置").performClick()
        compose.onNodeWithText("服务器地址").assertIsDisplayed()
        compose.onNodeWithText("高级设置").performClick()
        compose.onNodeWithText("服务器地址").assertDoesNotExist()
        compose.onNodeWithText("解除未完成，可重试").assertIsDisplayed()
    }

    @Test fun qualityUsesExplicitChoicesAndPausedDrawingToolsAreDisabled() {
        var quality by mutableStateOf("mid")
        var auto by mutableStateOf(true)
        var selectedTool = ""
        compose.setContent { AssistTheme {
            ToolOptions("pen", "red", false, quality, auto, false, "测试连接",
                { selectedTool = it }, {}, {}, { tier, automatic -> quality = tier; auto = automatic }, {})
        } }
        compose.onNodeWithText("画笔").assertIsNotEnabled()
        compose.onNodeWithText("高清").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("good", quality); assertFalse(auto); assertEquals("", selectedTool) }
        compose.onNodeWithText("流畅").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("bad", quality); assertFalse(auto) }
        compose.onNodeWithText("自动").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(auto) }
    }
}
