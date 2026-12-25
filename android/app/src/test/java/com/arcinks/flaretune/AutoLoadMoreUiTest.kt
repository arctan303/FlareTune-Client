package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.ui.AutoLoadMore
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
class AutoLoadMoreUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun loadsNearEndThenStopsOnFailureUntilRetry() {
        var hasMore by mutableStateOf(true)
        var failed by mutableStateOf(false)
        var loads = 0
        rule.setContent {
            FlareTuneTheme {
                val state = rememberLazyListState()
                LazyColumn(state = state, modifier = Modifier.fillMaxSize().testTag("auto_load_list")) {
                    items((0 until 30).map { "row-$it" }, key = { it }) { label ->
                        Text(label, Modifier.height(80.dp))
                    }
                    if (hasMore) {
                        item(key = "more") {
                            AutoLoadMore(
                                listState = state,
                                hasMore = hasMore,
                                loading = false,
                                loadingMore = false,
                                failed = failed,
                                load = { loads++ },
                                tag = "auto_load_more",
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(0, loads)

        rule.onNodeWithTag("auto_load_list").performScrollToIndex(24)
        rule.waitUntil(2_000) { loads == 1 }

        // 失败后停止自动触发，滚到底不再自动请求，尾部原位出现重试按钮。
        rule.runOnUiThread { failed = true }
        rule.waitForIdle()
        rule.onNodeWithTag("auto_load_list").performScrollToIndex(29)
        rule.waitForIdle()
        assertEquals(1, loads)
        rule.onNodeWithTag("auto_load_list").performScrollToIndex(30)
        rule.waitForIdle()
        assertEquals(1, loads)
        rule.onNodeWithTag("auto_load_more").assertIsDisplayed()

        rule.onNodeWithTag("auto_load_more").performClick()
        rule.waitForIdle()
        assertEquals(2, loads)
    }
}
