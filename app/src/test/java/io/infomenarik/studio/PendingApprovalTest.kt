package io.infomenarik.studio

import io.infomenarik.studio.data.PendingApproval
import io.infomenarik.studio.data.duplicateTitleMatches
import io.infomenarik.studio.data.mergeApprovalQueue
import io.infomenarik.studio.data.normalizeApprovalTitle
import io.infomenarik.studio.data.recordApprovalDecision
import io.infomenarik.studio.data.removeApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingApprovalTest {
    private fun approval(
        id: String,
        title: String = "CanCut, Editor Video Gratis!",
        master: String = "master",
        narator: String = "narator",
        naratorBatch2: String = "",
        videoFormat: String = "short",
        error: String = ""
    ) = PendingApproval(
        entryId = id,
        title = title,
        master = master,
        narator = narator,
        naratorBatch2 = naratorBatch2,
        videoFormat = videoFormat,
        error = error
    )

    @Test
    fun queueKeepsOrderAndSkipsDecidedOrDuplicateEntries() {
        val current = listOf(approval("a"))
        val merged = mergeApprovalQueue(
            current = current,
            incoming = listOf(approval("b"), approval("a"), approval("c"), approval("b")),
            decidedIds = setOf("c")
        )
        assertEquals(listOf("a", "b"), merged.map { it.entryId })
    }

    @Test
    fun rejectedOrAcceptedDecisionIsRecordedOnceAndLeavesQueue() {
        val queue = listOf(approval("a"), approval("b"))
        assertEquals(listOf("b"), removeApproval(queue, "a").map { it.entryId })
        assertEquals(listOf("old", "a"), recordApprovalDecision(listOf("old", "a"), "a"))
        assertEquals(listOf("a"), recordApprovalDecision(emptyList(), "a"))
    }

    @Test
    fun invalidEntriesCannotGenerate() {
        assertTrue(approval("ok").canGenerate)
        assertFalse(approval("empty", master = "").canGenerate)
        assertFalse(approval("error", error = "404").canGenerate)
        assertFalse(
            approval(
                "long",
                videoFormat = "long",
                naratorBatch2 = ""
            ).canGenerate
        )
        assertTrue(
            approval(
                "long-ok",
                videoFormat = "long",
                naratorBatch2 = "batch dua"
            ).canGenerate
        )
    }

    @Test
    fun duplicateTitleWarningUsesNormalizedTitle() {
        val first = approval("first", title = "CanCut — Editor Video Gratis!")
        val second = approval("second", title = "cancut editor video gratis")
        assertEquals(
            normalizeApprovalTitle(first.title),
            normalizeApprovalTitle(second.title)
        )
        val matches = duplicateTitleMatches(
            approval = second,
            queue = listOf(first, second),
            projectTitles = listOf("project-1" to "CanCut Editor Video Gratis"),
            jobTitles = listOf("job agy abc (menunggu agy)" to "CanCut, Editor Video Gratis!")
        )
        assertEquals(3, matches.size)
        assertTrue(matches.any { it.contains("first") })
        assertTrue(matches.any { it.contains("project-1") })
        assertTrue(matches.any { it.contains("job agy abc") })
    }
}
