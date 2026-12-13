package com.weartak.plugin.lace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaceEditorTest {
    private val fullReport = LaceReport(
        liquid = LaceStatus.YELLOW, ammo = LaceStatus.RED, casualty = LaceStatus.BLACK,
        equipment = LaceStatus.GREEN, urgentWia = 1, priorityWia = 2, routineWia = 3, kia = 4,
        liquidNeeds = "Water 2L", ammoDetails = "5.56; 4 mags", equipmentNotes = "Radio <down> & spare",
    )

    @Test
    fun explicitSaveOnly_persistsCompleteSnapshotAndRestoresOnReopen() = runBlocking {
        val host = Host()
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        assertEquals(null, host.saved.report)
        editor.edit(fullReport)
        assertEquals(0, host.mutations)
        assertEquals(null, host.saved.report)
        editor.save()
        assertEquals(1, host.mutations)
        assertEquals(fullReport, host.saved.report)
        assertEquals(fullReport, editor.state.value.draft)
        assertTrue(host.saved.active)
        val reopened = LaceEditor(host, Dispatchers.Unconfined)
        reopened.load()
        assertEquals(fullReport, reopened.state.value.draft)
        assertFalse(reopened.state.value.dirty)
    }

    @Test
    fun editsDuringSave_doNotReplaceSubmittedSnapshotOrGetCleared() = runBlocking {
        val host = Host()
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        editor.edit(fullReport)
        val newer = fullReport.copy(kia = 9)
        host.duringMutation = { editor.edit(newer) }
        editor.save()
        assertEquals(fullReport, host.saved.report)
        assertEquals(newer, editor.state.value.draft)
        assertTrue(editor.state.value.dirty)
    }

    @Test
    fun disableAndEnable_reuseSavedReportWithoutPublishingDraft() = runBlocking {
        val host = Host(fullReport)
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        editor.edit(fullReport.copy(liquidNeeds = "Unsaved"))
        editor.setActive(false)
        assertFalse(host.saved.active)
        assertEquals(fullReport, host.saved.report)
        editor.setActive(true)
        assertTrue(host.saved.active)
        assertEquals(fullReport, host.saved.report)
        assertEquals("Unsaved", editor.state.value.draft.liquidNeeds)
    }

    @Test
    fun reset_clearsSavedReportAndDraftOnlyAfterSuccess() = runBlocking {
        val host = Host(fullReport)
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        host.reject = true
        editor.reset()
        assertEquals(fullReport, editor.state.value.draft)
        assertEquals(fullReport, host.saved.report)
        assertTrue(editor.state.value.error)
        host.reject = false
        editor.reset()
        assertEquals(null, host.saved.report)
        assertFalse(host.saved.active)
        assertEquals(LaceReport(), editor.state.value.draft)
    }

    @Test
    fun reset_preservesEditsMadeDuringRequest() = runBlocking {
        val host = Host(fullReport)
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        val newer = fullReport.copy(ammoDetails = "New draft")
        host.duringMutation = { editor.edit(newer) }
        editor.reset()
        assertEquals(null, host.saved.report)
        assertEquals(newer, editor.state.value.draft)
    }

    @Test
    fun conflict_refreshesSavedRevisionButPreservesDraftForExplicitRetry() = runBlocking {
        val host = Host(fullReport)
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        val newer = fullReport.copy(urgentWia = 9)
        editor.edit(newer)
        host.saved = host.saved.copy(revision = 8, report = fullReport.copy(kia = 8))
        editor.save()
        assertEquals(0, host.mutations)
        assertEquals(8L, editor.state.value.saved?.revision)
        assertEquals(newer, editor.state.value.draft)
        assertTrue(editor.state.value.error)
        editor.save()
        assertEquals(newer, host.saved.report)
    }

    @Test
    fun lostAcknowledgement_reconcilesMutationWithoutDuplicateWrite() = runBlocking {
        val host = Host()
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        editor.edit(fullReport)
        host.loseReply = true
        editor.save()
        assertEquals(1, host.mutations)
        assertEquals(fullReport, editor.state.value.saved?.report)
        assertFalse(editor.state.value.error)
    }

    @Test
    fun unconfirmedFailure_blocksMutationsUntilSuccessfulReloadAndKeepsDraft() = runBlocking {
        val host = Host()
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        editor.edit(fullReport)
        host.disconnect = true
        editor.save()
        assertFalse(editor.state.value.ready)
        assertTrue(editor.state.value.error)
        assertEquals(fullReport, editor.state.value.draft)
        editor.save()
        assertEquals(0, host.mutations)
        host.disconnect = false
        editor.load()
        assertEquals(fullReport, editor.state.value.draft)
        editor.save()
        assertEquals(fullReport, host.saved.report)
    }

    @Test
    fun failedWriteWithReadableHost_doesNotReplayOrClaimSuccess() = runBlocking {
        val host = Host()
        val editor = LaceEditor(host, Dispatchers.Unconfined)
        editor.load()
        editor.edit(fullReport)
        host.failBeforeCommit = true
        editor.save()
        assertEquals(0, host.mutations)
        assertEquals(null, host.saved.report)
        assertEquals(fullReport, editor.state.value.draft)
        assertTrue(editor.state.value.ready)
        assertTrue(editor.state.value.error)
    }

    private class Host(report: LaceReport? = null) : LaceGateway {
        var saved = SavedLace(0, report, report != null, report != null, null)
        var mutations = 0
        var reject = false
        var disconnect = false
        var loseReply = false
        var failBeforeCommit = false
        var duringMutation: () -> Unit = {}

        override fun read(): SavedLace {
            if (disconnect) throw LaceConnectionException("Disconnected")
            return saved
        }

        override fun save(revision: Long, mutationId: String, report: LaceReport) =
            mutate(revision, mutationId) { saved.copy(report = report, active = true, contributing = true) }

        override fun reset(revision: Long, mutationId: String) =
            mutate(revision, mutationId) { saved.copy(report = null, active = false, contributing = false) }

        override fun setActive(revision: Long, mutationId: String, active: Boolean) =
            mutate(revision, mutationId) { saved.copy(active = active, contributing = active) }

        private fun mutate(revision: Long, id: String, update: () -> SavedLace): LaceReply {
            if (disconnect) throw LaceConnectionException("Disconnected")
            if (failBeforeCommit) throw LaceConnectionException("Write failed")
            if (reject || revision != saved.revision) return LaceReply(false, saved, "Rejected")
            mutations++
            saved = update().copy(revision = saved.revision + 1, lastMutationId = id)
            duringMutation()
            if (loseReply) throw LaceConnectionException("Reply lost")
            return LaceReply(true, saved, "")
        }
    }
}
