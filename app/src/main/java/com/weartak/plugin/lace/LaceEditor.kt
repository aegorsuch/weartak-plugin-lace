package com.weartak.plugin.lace

import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class SavedLace(
    val revision: Long,
    val report: LaceReport?,
    val active: Boolean,
    val contributing: Boolean,
    val lastMutationId: String?,
)

data class LaceReply(val accepted: Boolean, val state: SavedLace?, val message: String)

class LaceConnectionException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface LaceGateway {
    fun read(): SavedLace
    fun save(revision: Long, mutationId: String, report: LaceReport): LaceReply
    fun reset(revision: Long, mutationId: String): LaceReply
    fun setActive(revision: Long, mutationId: String, active: Boolean): LaceReply
}

data class LaceEditorState(
    val draft: LaceReport = LaceReport(),
    val saved: SavedLace? = null,
    val busy: Boolean = false,
    val ready: Boolean = false,
    val message: String = "",
    val error: Boolean = false,
) {
    val dirty: Boolean get() = draft != saved?.report
}

/** Draft edits never touch host state; only acknowledged mutations change the saved snapshot. */
class LaceEditor(
    private val gateway: LaceGateway,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableState = MutableStateFlow(LaceEditorState())
    val state = mutableState.asStateFlow()
    private var edited = false
    private var initialized = false

    fun edit(report: LaceReport) {
        edited = true
        mutableState.value = state.value.copy(draft = report)
    }

    fun showError(message: String) {
        mutableState.value = state.value.copy(message = message, error = true)
    }

    suspend fun load() {
        if (state.value.busy) return
        mutableState.value = state.value.copy(busy = true)
        try {
            val saved = withContext(io) { gateway.read() }
            val draft = if (!initialized && !edited) saved.report ?: LaceReport() else state.value.draft
            initialized = true
            mutableState.value = state.value.copy(
                draft = draft, saved = saved, busy = false, ready = true, message = "", error = false,
            )
        } catch (ex: CancellationException) {
            mutableState.value = state.value.copy(busy = false, ready = false)
            throw ex
        } catch (ex: LaceConnectionException) {
            mutableState.value = state.value.copy(busy = false, ready = false, message = ex.message.orEmpty(), error = true)
        }
    }

    suspend fun save() = mutate("Save", clearDraft = false) { saved, id, draft ->
        gateway.save(saved.revision, id, draft)
    }

    suspend fun reset() = mutate("Reset", clearDraft = true) { saved, id, _ ->
        gateway.reset(saved.revision, id)
    }

    suspend fun setActive(active: Boolean) = mutate(if (active) "Enable" else "Disable", clearDraft = false) { saved, id, _ ->
        gateway.setActive(saved.revision, id, active)
    }

    private suspend fun mutate(
        action: String,
        clearDraft: Boolean,
        operation: (SavedLace, String, LaceReport) -> LaceReply,
    ) {
        val before = state.value
        val saved = before.saved ?: return
        if (before.busy || !before.ready) return
        val id = UUID.randomUUID().toString()
        mutableState.value = before.copy(busy = true, message = "", error = false)
        try {
            val reply = withContext(io) { operation(saved, id, before.draft) }
            if (reply.accepted && reply.state != null) {
                if (reply.state.lastMutationId != id) {
                    throw LaceConnectionException("WearTAK acknowledgement did not match this request.")
                }
                acknowledge(reply.state, before.draft, clearDraft, when (action) {
                    "Save" -> "Saved for self-marker remarks."
                    "Reset" -> "Saved report cleared. LACE remarks off."
                    "Enable" -> "Saved report enabled for remarks."
                    else -> "LACE remarks off. Saved report retained."
                })
            } else {
                mutableState.value = state.value.copy(
                    saved = reply.state ?: saved, busy = false, ready = reply.state != null,
                    message = reply.message, error = true,
                )
            }
        } catch (ex: LaceConnectionException) {
            // A failed Binder reply may follow a committed write. Read once; never replay blindly.
            try {
                val current = withContext(io) { gateway.read() }
                if (current.lastMutationId == id) {
                    acknowledge(current, before.draft, clearDraft, "$action confirmed.")
                } else {
                    mutableState.value = state.value.copy(
                        saved = current, busy = false, ready = true,
                        message = "$action not confirmed. Saved state reloaded; review and try again.", error = true,
                    )
                }
            } catch (readFailure: LaceConnectionException) {
                mutableState.value = state.value.copy(
                    busy = false, ready = false,
                    message = "$action not confirmed. ${ex.message} Reload before trying again. ${readFailure.message}",
                    error = true,
                )
            }
        }
    }

    private fun acknowledge(saved: SavedLace, submitted: LaceReport, clearDraft: Boolean, message: String) {
        val draft = if (clearDraft && state.value.draft == submitted) LaceReport() else state.value.draft
        mutableState.value = state.value.copy(
            draft = draft, saved = saved, busy = false, ready = true, message = message, error = false,
        )
    }
}
