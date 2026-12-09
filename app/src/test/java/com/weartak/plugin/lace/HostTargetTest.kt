package com.weartak.plugin.lace

import android.os.Bundle
import com.weartak.plugin.lace.host.LacePluginRuntime
import com.weartak.plugin.sdk.model.PluginInitParcel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HostTargetTest {
    @Test
    fun launchCandidates_devNeverFallsBackToProduction() {
        val candidates = HostTarget.launchCandidates("com.weartak.wearos")
        if (BuildConfig.BUILD_TYPE == "dev") {
            assertEquals(listOf("com.weartak.wearos.dev"), candidates)
        } else {
            assertEquals(
                listOf("com.weartak.wearos", "com.aitech.weartak_civ", "com.aitech.weartak_civ.dev"),
                candidates,
            )
        }
    }

    @Before
    fun setUp() {
        LacePluginRuntime.resetForTests()
    }

    @After
    fun tearDown() {
        LacePluginRuntime.resetForTests()
    }

    @Test
    fun lateRenamedHostAttachment_updatesActiveCollector() = runBlocking {
        withTimeout(5_000) {
            val targets = HostTarget.hostPackageNames.produceIn(this)
            try {
                assertNull(targets.receive())
                attachHost("com.weartak.wearos")
                assertEquals("com.weartak.wearos", targets.receive())
            } finally {
                targets.cancel()
            }
        }
    }

    @Test
    fun hostChange_replacesPreviouslyAttachedLegacyHost() = runBlocking {
        withTimeout(5_000) {
            attachHost("com.aitech.weartak_civ")
            val targets = HostTarget.hostPackageNames.produceIn(this)
            try {
                assertEquals("com.aitech.weartak_civ", targets.receive())
                attachHost("com.weartak.wearos")
                assertEquals("com.weartak.wearos", targets.receive())
            } finally {
                targets.cancel()
            }
        }
    }

    @Test
    fun newCollector_readsHostChangedWhileNotCollecting() = runBlocking {
        withTimeout(5_000) {
            assertNull(HostTarget.hostPackageNames.first())
            attachHost("com.weartak.wearos")
            assertEquals("com.weartak.wearos", HostTarget.hostPackageNames.first())
        }
    }

    @Test
    fun detach_preservesLastHostForReturnNavigation() = runBlocking {
        withTimeout(5_000) {
            attachHost("com.weartak.wearos")
            LacePluginRuntime.detachHost()
            assertEquals("com.weartak.wearos", HostTarget.hostPackageNames.first())
        }
    }

    private fun attachHost(packageName: String) {
        LacePluginRuntime.attachHost(
            PluginInitParcel(packageName, 1000, "com.weartak.plugin.lace", Bundle()),
            null,
            null,
            null,
        )
    }
}
