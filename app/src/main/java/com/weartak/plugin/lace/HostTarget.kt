package com.weartak.plugin.lace

import com.weartak.plugin.lace.host.LacePluginRuntime
import com.weartak.plugin.lace.host.LacePluginSnapshotObserver
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

object HostTarget {
    fun launchCandidates(attachedHost: String?): List<String> =
        if (BuildConfig.DEV_HOST_PACKAGE.isNotEmpty()) {
            listOf(BuildConfig.DEV_HOST_PACKAGE)
        } else {
            listOfNotNull(attachedHost) + listOf("com.aitech.weartak_civ", "com.aitech.weartak_civ.dev")
        }

    val hostPackageName: String?
        get() = LacePluginRuntime.currentSnapshot().hostPackageName

    val hostPackageNames = callbackFlow {
        val observer = LacePluginSnapshotObserver { trySend(Unit) }
        LacePluginRuntime.addObserver(observer)
        trySend(Unit)
        awaitClose { LacePluginRuntime.removeObserver(observer) }
    }.buffer(Channel.CONFLATED)
        // Read current state on the collector, not potentially out-of-order Binder callbacks.
        .map { hostPackageName }
        .distinctUntilChanged()
}
