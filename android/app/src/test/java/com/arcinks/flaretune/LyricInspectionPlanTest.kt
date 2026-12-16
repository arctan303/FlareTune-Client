package com.arcinks.flaretune

import com.arcinks.flaretune.model.LyricCandidate
import com.arcinks.flaretune.ui.initialLyricInspections
import com.arcinks.flaretune.ui.nextLyricInspectionBatch
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricInspectionPlanTest {
    private fun hit(source: String, id: Int) = LyricCandidate(source, id.toString(), "Song", "Artist")

    @Test fun coversEveryFirstThenEverySecondInMatchOrderAcrossBatches() {
        val first = listOf("a", "b", "c", "d", "e").map { hit(it, 1) }
        val second = listOf("a", "c", "d", "b").map { hit(it, 2) }
        val summaries = (1..50).map { hit("a", it) } + first.drop(1) + second.drop(1)
        val plan = initialLyricInspections(summaries)
        val checked = mutableSetOf<LyricCandidate>()
        assertEquals(first.take(4), nextLyricInspectionBatch(plan, checked))
        // Failed attempts are checked too. The last source must not starve on retries.
        checked.addAll(first.take(4))
        assertEquals(first.takeLast(1) + second.take(3), nextLyricInspectionBatch(plan, checked))
        checked.addAll(nextLyricInspectionBatch(plan, checked))
        assertEquals(second.takeLast(1), nextLyricInspectionBatch(plan, checked))
        checked.addAll(second)
        assertEquals(emptyList<LyricCandidate>(), nextLyricInspectionBatch(plan, checked))
        assertEquals(first.take(4), nextLyricInspectionBatch(plan, emptySet()))
    }

    @Test fun fillsOnlyTheFirstBatchAndDoesNotRecheckASingleNativeRecording() {
        val single = (1..60).map { hit("a", it) }
        val native = hit("youtube", 1)
        assertEquals(single.take(4), initialLyricInspections(single))
        assertEquals(listOf(single.first(), native) + single.subList(1, 3), initialLyricInspections(single + native))
        assertEquals(listOf(native), initialLyricInspections(listOf(native)))
        assertEquals(emptyList<LyricCandidate>(), initialLyricInspections(emptyList()))
    }
}
