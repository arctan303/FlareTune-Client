package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.ui.*
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
class LyricSourceCoverageUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val song = mutableStateOf(Song("track", "Song", "Artist", "Album", 180.0, "https://fixture.invalid/a.mp3"))
    private val visible = mutableStateOf(true)
    private val actions = SourceCoverageActions()
    private var preview: LyricWorkbenchPreviewState = LyricWorkbenchPreviewState.None

    private fun search() {
        rule.setContent {
            FlareTuneTheme {
                if (visible.value) LyricWorkbenchBar(
                    song = song.value, online = true, playing = false, onTogglePlay = null, actions = actions,
                    onPreviewStateChange = { preview = it }, onDismiss = { visible.value = false },
                    onSaved = { error("Preview must not save") },
                )
            }
        }
        rule.onNodeWithTag("lyric_workbench_search").performClick()
        rule.runOnIdle {
            assertEquals(listOf(listOf("a1", "b1", "c1", "d1"), listOf("e1", "a2", "b2", "c2")), actions.batches)
            assertEquals("a/a1", (preview as LyricWorkbenchPreviewState.Ready).candidateKey)
        }
    }

    @Test fun secondRoundCanWinButNeverReplacesAnExplicitChoice() {
        search()
        val chosen = "lyric_workbench_candidate_b1"
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(chosen))
        rule.onNodeWithTag(chosen).performClick()
        rule.runOnIdle { actions.secondBatch.complete(Unit) }
        rule.runOnIdle {
            assertEquals(listOf("d2", "e2"), actions.batches.last())
            assertEquals(3, actions.batches.size)
            assertEquals("b/b1", (preview as LyricWorkbenchPreviewState.Ready).candidateKey)
        }
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(chosen))
        rule.onNodeWithTag(chosen).assertIsSelected()
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag("lyric_workbench_check_more"))
        rule.onNodeWithTag("lyric_workbench_check_more").performClick()
        rule.runOnIdle {
            assertEquals(listOf("a3", "a4", "a5", "a6"), actions.batches.last())
            assertEquals("b/b1", (preview as LyricWorkbenchPreviewState.Ready).candidateKey)
        }
    }

    @Test fun aFailedMiddleBatchDoesNotHideTheLastSourcesWinner() {
        actions.failMiddle = true
        search()
        rule.runOnIdle { actions.secondBatch.complete(Unit) }
        rule.runOnIdle {
            val best = preview as LyricWorkbenchPreviewState.Ready
            assertEquals("e/e2", best.candidateKey)
            assertEquals(24, best.preview.score)
            assertEquals(3, actions.batches.size)
        }
    }

    @Test fun changingSongCancelsEvenIfTheOldProviderReturnsAfterCancellation() {
        search()
        rule.runOnIdle { song.value = song.value.copy(id = "other") }
        rule.onNodeWithTag("lyric_workbench_search").assertExists()
        checkCancellation()
    }

    @Test fun closingStopsAutomaticChecks() {
        search()
        rule.onNodeWithTag("lyric_workbench_close").performClick()
        rule.onNodeWithTag("lyric_workbench_page").assertDoesNotExist()
        checkCancellation()
    }

    @Test fun automaticWinnerStaysAnchoredAtStartAndSelectingUncheckedCandidateFreezesOrderInPlace() {
        search()
        rule.runOnIdle { actions.secondBatch.complete(Unit) }
        rule.waitForIdle()
        // Automatic scoring promoted e/e2 to index 0; viewport must stay anchored at the start showing e2.
        rule.onNodeWithTag("lyric_workbench_candidate_e2").assertIsDisplayed()
        rule.onNodeWithTag("lyric_workbench_candidate_e2").assertIsSelected()

        // Scroll to an unchecked later candidate (a10), give it a higher score when tapped, and verify it stays visible in place.
        actions.boostIds += "a10"
        val uncheckedTag = "lyric_workbench_candidate_a10"
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(uncheckedTag))
        rule.onNodeWithTag(uncheckedTag).performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("a/a10", (preview as LyricWorkbenchPreviewState.Ready).candidateKey)
        }
        rule.onNodeWithTag(uncheckedTag).assertIsDisplayed()
        rule.onNodeWithTag(uncheckedTag).assertIsSelected()
    }

    private fun checkCancellation() {
        rule.runOnIdle {
            assertTrue(actions.cancelled)
            assertEquals(2, actions.batches.size)
            assertEquals(LyricWorkbenchPreviewState.None, preview)
        }
    }
}

private class SourceCoverageActions : ClientActions {
    val secondBatch = CompletableDeferred<Unit>()
    val batches = mutableListOf<List<String>>()
    var failMiddle = false
    var cancelled = false
    val boostIds = mutableSetOf<String>()

    override suspend fun searchLyricCandidates(song: Song, query: LyricSearchQuery): LyricCandidateSession {
        val summaries = (1..52).map { "a" + it } +
            listOf("b1", "c1", "d1", "e1", "b2", "c2", "d2", "e2")
        return LyricCandidateSession(
            song.id, query, LyricWorkspace("recording", 7, "prior-file", LyricDocument()),
            LyricCandidateSearchResult(summaries.map { LyricCandidate(it.take(1), it, it, query.artist) }), 0L,
        )
    }

    override suspend fun inspectLyricCandidates(
        song: Song, session: LyricCandidateSession, candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> {
        batches += candidates.map { it.providerLyricId }
        if (batches.size == 2) {
            try {
                secondBatch.await()
            } catch (_: CancellationException) {
                // Some transports can still finish. The UI must discard a stale success.
                cancelled = true
            }
            if (failMiddle) error("Source temporarily unavailable")
        }
        return candidates.associateWith {
            val boosted = it.providerLyricId in boostIds
            val winner = it.providerLyricId == "e2" || boosted
            val score = when {
                boosted -> 99
                it.providerLyricId == "e2" -> 24
                else -> 19
            }
            Result.success(LyricCandidatePreview(
                lines = listOf(LyricLine(it.title, timeSeconds = 4.0)), syncMode = if (winner) "word" else "line",
                score = score, versionPoints = 11, syncPoints = if (winner) 12 else 8,
                translationPoints = if (winner) 1 else 0, versionEvidence = "aligned",
                translationAvailable = winner, translationLanguage = "zh".takeIf { winner },
            ))
        }
    }

    override fun navigate(destination: MainDestination) = Unit
    override fun loadMoreAlbums() = Unit
    override fun openAlbum(album: Album) = Unit
    override fun closeAlbum() = Unit
    override fun login(instanceUrl: String, username: String, password: String) = Unit
    override fun changePassword(currentPassword: String, newPassword: String) = Unit
    override fun logout() = Unit
    override fun search(query: String) = Unit
    override fun selectTab(tab: LibraryTab) = Unit
    override fun refresh() = Unit
    override fun loadMore() = Unit
    override fun playSong(song: Song) = Unit
    override fun togglePlay() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun toggleShuffle() = Unit
    override fun cycleRepeat() = Unit
    override fun selectQueueItem(index: Int) = Unit
    override fun retryPlayback() = Unit
}
