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
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ContextHelp
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.ExpandableSection
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphButton
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.PriorityToolbar
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.ToolOptions
import com.lcw.assist.ui.Ui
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
            compose.onNodeWithContentDescription("撤销").assertIsDisplayed()
            val current = compose.onNodeWithContentDescription("指示点").fetchSemanticsNode().boundsInRoot
            val undo = compose.onNodeWithContentDescription("撤销").fetchSemanticsNode().boundsInRoot
            assertEquals("常用工具保持同一行", current.center.y, undo.center.y, 1f)
            compose.onNodeWithContentDescription("更多工具").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(opened) }
        }
    }

    @Test fun familiarSettingsIconHasAccessibleNameAndHelpAppearsOnlyOnDemand() {
        var settingsOpened = false
        compose.setContent { AssistTheme { Column {
            GlyphButton(Glyph.Settings, "设置") { settingsOpened = true }
            ContextHelp("两台手机先配对，再请求共享。")
        } } }
        compose.onNodeWithText("两台手机先配对，再请求共享。").assertDoesNotExist()
        compose.onNodeWithContentDescription("设置").assertHasClickAction().performClick()
        compose.runOnIdle { assertTrue(settingsOpened) }
        compose.onNodeWithText("使用帮助").performClick()
        compose.onNodeWithText("两台手机先配对，再请求共享。").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.onNodeWithText("两台手机先配对，再请求共享。").assertDoesNotExist()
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
