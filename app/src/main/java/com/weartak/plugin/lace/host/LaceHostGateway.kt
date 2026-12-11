package com.weartak.plugin.lace.host

import android.os.RemoteException
import android.util.Log
import com.weartak.plugin.lace.LaceConnectionException
import com.weartak.plugin.lace.LaceGateway
import com.weartak.plugin.lace.LaceReply
import com.weartak.plugin.lace.LaceReport
import com.weartak.plugin.lace.LaceStatus
import com.weartak.plugin.lace.SavedLace
import com.weartak.plugin.sdk.lace.LaceContract
import com.weartak.plugin.sdk.lace.aidl.ILaceControlV1
import com.weartak.plugin.sdk.lace.model.LaceReportParcel
import com.weartak.plugin.sdk.lace.model.LaceResultCode
import com.weartak.plugin.sdk.lace.model.LaceResultParcel
import com.weartak.plugin.sdk.lace.model.LaceStateParcel

object LaceHostGateway : LaceGateway {
    override fun read(): SavedLace = call {
        val reply = it.read().toReply()
        if (!reply.accepted) throw LaceConnectionException(reply.message)
        requireNotNull(reply.state)
    }

    override fun save(revision: Long, mutationId: String, report: LaceReport): LaceReply {
        report.validationError()?.let { return LaceReply(false, read(), it) }
        return call { it.save(revision, mutationId, report.toParcel()).toReply() }
    }

    override fun reset(revision: Long, mutationId: String): LaceReply =
        call { it.reset(revision, mutationId).toReply() }

    override fun setActive(revision: Long, mutationId: String, active: Boolean): LaceReply =
        call { it.setActive(revision, mutationId, active).toReply() }

    private fun <T> call(block: (ILaceControlV1) -> T): T {
        try {
            return block(LacePluginRuntime.requireLaceControl())
        } catch (ex: RemoteException) {
            Log.w("LaceHostGateway", "LACE host call failed", ex)
            throw LaceConnectionException("WearTAK connection failed.", ex)
        } catch (ex: RuntimeException) {
            Log.w("LaceHostGateway", "LACE host returned an invalid response", ex)
            throw LaceConnectionException("WearTAK could not complete the request.", ex)
        }
    }
}

internal fun LaceReport.toParcel() = LaceReportParcel(
    liquid = liquid.name, ammo = ammo.name, casualty = casualty.name, equipment = equipment.name,
    urgentWia = urgentWia, priorityWia = priorityWia, routineWia = routineWia, kia = kia,
    liquidNeeds = liquidNeeds, ammoDetails = ammoDetails, equipmentNotes = equipmentNotes,
)

internal fun LaceReport.validationError(): String? {
    listOf("Liquid needs" to liquidNeeds, "Ammo details" to ammoDetails, "Equipment remarks" to equipmentNotes)
        .forEach { (name, note) ->
            if (!LaceContract.isValidNote(note)) {
                return "$name: max ${LaceContract.MAX_TEXT_CHARS} UTF-16 units; remove invalid or control characters."
            }
        }
    return if (LaceContract.isValidReport(toParcel())) null else "Casualty counts must be between 0 and 99."
}

private fun LaceStateParcel.toSaved(): SavedLace {
    require(revision >= 0 && (!active || report != null) && (!contributing || active)) { "Invalid LACE state" }
    val value = report?.let {
        require(LaceContract.isValidReport(it)) { "Invalid saved LACE report" }
        LaceReport(
            liquid = LaceStatus.valueOf(it.liquid), ammo = LaceStatus.valueOf(it.ammo),
            casualty = LaceStatus.valueOf(it.casualty), equipment = LaceStatus.valueOf(it.equipment),
            urgentWia = it.urgentWia, priorityWia = it.priorityWia, routineWia = it.routineWia, kia = it.kia,
            liquidNeeds = it.liquidNeeds.orEmpty(), ammoDetails = it.ammoDetails.orEmpty(),
            equipmentNotes = it.equipmentNotes.orEmpty(),
        )
    }
    return SavedLace(revision, value, active, contributing, lastMutationId)
}

private fun LaceResultParcel.toReply(): LaceReply {
    require(accepted == (code == LaceResultCode.OK)) { "Inconsistent LACE result" }
    require(!accepted || (code == LaceResultCode.OK && state != null)) { "Invalid LACE acknowledgement" }
    val message = when (code) {
        LaceResultCode.OK -> "Saved for self-marker remarks."
        LaceResultCode.REVISION_CONFLICT -> "Saved LACE changed. Your edits remain; review and save again."
        LaceResultCode.INVALID_REQUEST -> "WearTAK rejected the report. Check counts and notes."
        LaceResultCode.UNAUTHORIZED -> "WearTAK did not authorize LACE. Check plugin approval."
        LaceResultCode.INACTIVE_SESSION -> "LACE session expired. Reopen WearTAK and reload."
        LaceResultCode.PERSISTENCE_FAILED -> "WearTAK could not store LACE. Your edits remain; try again."
        else -> "WearTAK returned an unsupported LACE result. Reload before trying again."
    }
    return LaceReply(accepted, state?.toSaved(), message)
}
