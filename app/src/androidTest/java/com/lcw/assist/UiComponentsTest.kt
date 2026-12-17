package com.lcw.assist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.LocalLargeMode
import com.lcw.assist.ui.displayDensity
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ContextHelp
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.ExpandableSection
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphButton
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.PriorityToolbar
import com.lcw.assist.ui.ReceiveControl
import com.lcw.assist.ui.ToolIcon
import com.lcw.assist.ui.ToolKind
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.ToolOptions
import com.lcw.assist.ui.Ui
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UiComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun displayModeRespectsSystemFontSizeAndKeepsPhysicalDensity() {
        for (scale in listOf(0.85f, 1f, 1.5f, 2f, 2.2f)) {
            val device = Density(2.625f, scale)
            assertSame(device, displayDensity(device, false))
            val large = displayDensity(device, true)
            assertEquals(device.density, large.density, 0f)
            assertTrue(large.fontScale >= scale)
            assertTrue(large.fontScale >= 1.32f)
            if (scale >= 2f) assertSame(device, large)
        }
    }

    @Test fun narrowReceiveLabelKeepsBothWordsAndOneSwitch() {
        var receiving by mutableStateOf(true)
        compose.setContent {
            val device = Density(LocalDensity.current.density, 2f)
            CompositionLocalProvider(LocalDensity provides device, LocalLargeMode provides true) {
                Box(Modifier.width(202.dp)) { ReceiveControl(receiving) { receiving = it } }
            }
        }
        val lines = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("接收协助", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
        val layout = lines.single()
        assertEquals(2, layout.lineCount)
        assertEquals(2, layout.getLineStart(1))
        compose.onNodeWithText("接收协助").assertIsOn().assertHeightIsAtLeast(80.dp).performClick().assertIsOff()
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    @Test fun undoArrowHeadMeetsTheShaftAtBothSizes() {
        val sizes = listOf(24, 30)
        compose.setContent {
            Row {
                for (side in sizes) ToolIcon(ToolKind.Undo, Color.White,
                    Modifier.size(side.dp).background(Color.Black).testTag("undo-$side"))
            }
        }
        for (side in sizes) {
            val pixels = compose.onNodeWithTag("undo-$side").captureToImage().toPixelMap()
            fun hasInk(x: Int, y: Int) = pixels[pixels.width * x / 100, pixels.height * y / 100].red > 0.45f
            // 箭尖、上下两翼、横线和回弯末端。旧圆弧图标在下翼与横线处会断开。
            assertTrue(hasInk(36, 18) && hasInk(36, 64) && hasInk(87, 82))
            assertTrue((13..49).all { hasInk(it, 41) })
        }
    }

    @Test fun toolbarRetainsEssentialActionsAcrossWidthsAndFontScales() {
        var width by mutableIntStateOf(320)
        var scale by mutableFloatStateOf(1f)
        var opened by mutableStateOf(false)
        var big by mutableStateOf(false)
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // 600dp 的测试窗口也必须完整落在实际屏幕内，否则只是在测试宿主裁剪。
                val ratio = minOf(1f, maxWidth / width.dp)
                val device = Density(LocalDensity.current.density * ratio, scale)
                CompositionLocalProvider(LocalDensity provides displayDensity(device, big), LocalLargeMode provides big) {
                    Column(Modifier.width(width.dp).background(Ui.LiveBg).padding(8.dp)) {
                        PriorityToolbar("tap", false, true, true, {}, {}, {}, { opened = true })
                    }
                }
            }
        }
        for (w in listOf(320, 360, 600)) for (font in listOf(1f, 1.5f, 2f)) for (large in listOf(false, true)) {
            compose.runOnIdle {
                width = w
                scale = font
                big = large
                opened = false
            }
            compose.onNodeWithText("指示点").assertIsDisplayed()
            compose.onNodeWithContentDescription("撤销").assertIsDisplayed()
            val current = compose.onNodeWithContentDescription("指示点").fetchSemanticsNode().boundsInRoot
            val undo = compose.onNodeWithContentDescription("撤销").fetchSemanticsNode().boundsInRoot
            assertEquals("常用工具保持同一行", current.center.y, undo.center.y, 1f)
            val more = compose.onNodeWithContentDescription("更多工具").assertIsDisplayed()
            more.assertHeightIsAtLeast(if (large) 56.dp else 48.dp)
            assertEquals("更多工具保持同一行", current.center.y, more.fetchSemanticsNode().boundsInRoot.center.y, 1f)
            more.performClick()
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
