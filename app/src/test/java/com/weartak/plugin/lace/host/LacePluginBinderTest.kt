package com.weartak.plugin.lace.host

import android.os.Bundle
import com.weartak.plugin.lace.BuildConfig
import com.weartak.plugin.lace.LaceReport
import com.weartak.plugin.lace.LaceConnectionException
import com.weartak.plugin.lace.LaceStatus
import com.weartak.plugin.sdk.lace.LaceContract
import com.weartak.plugin.sdk.lace.aidl.ILaceControlV1
import com.weartak.plugin.sdk.lace.model.LaceReportParcel
import com.weartak.plugin.sdk.lace.model.LaceStateParcel
import com.weartak.plugin.sdk.lace.model.LaceResultParcel
import com.weartak.plugin.sdk.lace.model.LaceResultCode
import com.weartak.plugin.sdk.aidl.IWearTakHostCallback
import com.weartak.plugin.sdk.aidl.IWearTakMapLayerControl
import com.weartak.plugin.sdk.aidl.IWearTakPluginControl
import com.weartak.plugin.sdk.model.AlertRequestParcel
import com.weartak.plugin.sdk.model.CotRequestParcel
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleEvent
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleMachine
import com.weartak.plugin.sdk.model.DeviceStatusParcel
import com.weartak.plugin.sdk.model.HostCapabilitiesParcel
import com.weartak.plugin.sdk.model.HostSettingsParcel
import com.weartak.plugin.sdk.model.CotReadyEventParcel
import com.weartak.plugin.sdk.model.PluginErrorCodes
import com.weartak.plugin.sdk.model.PluginErrorParcel
import com.weartak.plugin.sdk.model.PluginInitParcel
import com.weartak.plugin.sdk.model.MapLayerCommandParcel
import com.weartak.plugin.sdk.model.MarkerParcel
import com.weartak.plugin.sdk.model.PluginLifecycleState
import com.weartak.plugin.sdk.model.PluginStatusParcel
import com.weartak.plugin.sdk.model.SensorEventParcel
import com.weartak.plugin.sdk.model.SharedBufferParcel
import com.weartak.plugin.sdk.model.SettingsApplyMode
import com.weartak.plugin.sdk.model.ToastRequestParcel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Robolectric

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LacePluginBinderTest {

    private val hostPackage = if (BuildConfig.DEV_HOST_PACKAGE.isNotEmpty()) {
        BuildConfig.DEV_HOST_PACKAGE
    } else {
        "com.aitech.weartak_civ"
    }

    private var lifecycle: PluginLifecycleMachine? = null
    private var binder: LacePluginBinder? = null

    private fun newBinderPair(): Pair<PluginLifecycleMachine, LacePluginBinder> {
        val lc = PluginLifecycleMachine()
        lc.dispatch(PluginLifecycleEvent.BIND_ATTACHED)
        val b = LacePluginBinder(lc)
        lifecycle = lc
        binder = b
        return lc to b
    }

    @After
    fun tearDown() {
        binder?.shutdownPlugin()
        LacePluginRuntime.resetForTests()
        binder = null
        lifecycle = null
    }

    private fun driveToRunning(b: LacePluginBinder, cb: RecordingHostCallback) {
        b.registerHostCallback(cb)
        b.initializePluginV2(null, null, null)
        b.startPlugin()
        assertEquals(PluginLifecycleState.RUNNING, b.getStatus().state)
    }

    @Test
    fun initializePlugin_legacyStub_doesNotAdvanceLifecycle() {
        val (_, b) = newBinderPair()
        b.initializePlugin(null, null)
        assertEquals(PluginLifecycleState.BOUND, b.getStatus().state)
    }

    @Test
    fun capabilities_launchLaceActivityInsteadOfHostedPlaceholders() {
        val (_, b) = newBinderPair()
        val caps = b.getCapabilities()
        assertFalse(caps.hostedMainUi)
        assertTrue(caps.externalMainActivity)
        assertFalse(caps.hostedSettingsUi)
        assertFalse(caps.externalSettingsActivity)
    }

    @Test
    fun invokeMainUiAction_helloWorld_updatesLastAction() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        driveToRunning(b, cb)
        b.invokeMainUiAction(LacePluginRuntime.ACTION_HELLO_WORLD, Bundle())
        assertEquals(LacePluginRuntime.ACTION_HELLO_WORLD, b.getMainUiState().getString("last_action"))
        assertTrue(b.getMainUiState().getString("last_message")?.contains("hello") == true)
    }

    @Test
    fun laceSave_requiresTypedCapabilityAndNeverDispatchesChat() {
        val (_, b) = newBinderPair()
        val control = RecordingPluginControl()
        b.registerHostCallback(RecordingHostCallback())
        b.initializePluginV2(PluginInitParcel(hostPackage, 1000, BuildConfig.APPLICATION_ID, Bundle()), control, null)
        assertTrue(LacePluginRuntime.isHostAttached())
        try {
            LaceHostGateway.read()
            fail("Legacy host must require an update")
        } catch (ex: LaceConnectionException) {
            assertTrue(ex.message.orEmpty().contains("Update WearTAK"))
        }

        val lace = RecordingLaceControl()
        b.initializePluginV3(
            PluginInitParcel(hostPackage, 1000, BuildConfig.APPLICATION_ID,
                Bundle().apply {
                    putBoolean(LaceContract.EXTRA_CAPABILITY, true)
                    putBinder(LaceContract.EXTRA_CONTROL, lace)
                }),
            control, null, null,
        )
        val report = LaceReport(
            liquid = LaceStatus.YELLOW, ammo = LaceStatus.RED, casualty = LaceStatus.BLACK,
            urgentWia = 1, priorityWia = 2, routineWia = 3, kia = 4,
            liquidNeeds = "Water; 2L", ammoDetails = "5.56 <4>", equipmentNotes = "Radio & spare",
        )
        val outcome = LaceHostGateway.save(0, "save-1", report)
        assertTrue(outcome.accepted)
        assertEquals(report, outcome.state?.report)
        assertEquals(report, LaceHostGateway.read().report)
        assertFalse(LaceHostGateway.setActive(1, "off-1", false).state!!.active)
        assertEquals(report, LaceHostGateway.read().report)
        assertTrue(LaceHostGateway.setActive(2, "on-1", true).state!!.active)
        assertEquals(null, LaceHostGateway.reset(3, "reset-1").state!!.report)
        assertTrue(control.cotRequests.isEmpty())
        b.initializePluginV2(null, control, null)
        try {
            LaceHostGateway.read()
            fail("Reattaching without capability must clear the old LACE control")
        } catch (ex: LaceConnectionException) {
            assertTrue(ex.message.orEmpty().contains("Update WearTAK"))
        }
        b.shutdownPlugin()
        try {
            LaceHostGateway.read()
            fail("Detached host must not remain usable")
        } catch (ex: LaceConnectionException) {
            assertTrue(ex.message.orEmpty().contains("not connected"))
        }
    }

    @Test
    fun laceSave_rejectsOverlongAndInvalidUnicodeNotesWithoutTruncationOrWrite() {
        val (_, b) = newBinderPair()
        val lace = RecordingLaceControl()
        b.initializePluginV2(
            PluginInitParcel(hostPackage, 1000, BuildConfig.APPLICATION_ID,
                Bundle().apply {
                    putBoolean(LaceContract.EXTRA_CAPABILITY, true)
                    putBinder(LaceContract.EXTRA_CONTROL, lace)
                }),
            RecordingPluginControl(), null,
        )
        listOf("x".repeat(513), "\uD800", "bad\nnote", "bad\uFFFFnote").forEach { invalid ->
            val reply = LaceHostGateway.save(0, "invalid", LaceReport(equipmentNotes = invalid))
            assertFalse(reply.accepted)
        }
        assertEquals(null, lace.saved.report)
        val report = LaceReport(equipmentNotes = "x".repeat(510) + "\uD83D\uDE00")
        assertTrue(LaceHostGateway.save(0, "boundary", report).accepted)
        assertEquals(report, LaceHostGateway.read().report)
    }

    @Test
    fun mapRun_withoutHost_returnsNotAttached() {
        LacePluginRuntime.resetForTests()
        val outcome = LacePluginRuntime.runMapDemo()
        assertFalse(outcome.success)
        assertFalse(outcome.attached)
        assertTrue(outcome.message.contains("NOT_ATTACHED"))
    }

    @Test
    fun cepRun_removeDoesNotNeedAssetWhenCleared() {
        val service = Robolectric.buildService(LacePluginService::class.java).create().get()
        try {
            LacePluginRuntime.resetForTests()
            val (_, b) = newBinderPair()
            val cb = RecordingHostCallback()
            val control = RecordingPluginControl(
                hostCapabilities = HostCapabilitiesParcel(cepRules = true),
            )
            b.registerHostCallback(cb)
            b.initializePluginV2(null, control, null)
            b.startPlugin()

            val removeOutcome = LacePluginRuntime.runCepDemo(Bundle().apply { putString("operation", "remove") })
            assertTrue(removeOutcome.success)
            assertTrue(removeOutcome.message.contains("removed"))
            assertEquals(1, control.unregisterCalls.size)
            assertTrue(control.registerCalls.isEmpty())
        } finally {
            service.onDestroy()
            LacePluginRuntime.resetForTests()
        }
    }

    @Test
    fun mapRun_addAndRemove_routesThroughLayerCommands() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        val control = RecordingPluginControl(
            hostCapabilities = HostCapabilitiesParcel(mapLayers = true),
        )
        b.registerHostCallback(cb)
        b.initializePluginV2(null, control, null)
        b.startPlugin()

        val addOutcome = LacePluginRuntime.runMapDemo()
        assertTrue(addOutcome.success)
        assertTrue(addOutcome.message.contains("published"))
        assertEquals(1, control.mapLayerControl.commands.size)
        assertEquals(1, control.mapLayerControl.commands.single().commandCode)

        val removeOutcome = LacePluginRuntime.runMapDemo(Bundle().apply { putString("operation", "remove") })
        assertTrue(removeOutcome.success)
        assertTrue(removeOutcome.message.contains("removed"))
        assertEquals(2, control.mapLayerControl.commands.size)
        assertEquals(2, control.mapLayerControl.commands.last().commandCode)
    }

    @Test
    fun restartRequiredWhileRunning_transitionsToReadyAndUpdatesDerivedState() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        driveToRunning(b, cb)
        cb.clearNotifications()
        b.applySettings(Bundle().apply { putBoolean("enable_stream", false) })
        assertEquals(PluginLifecycleState.READY, b.getStatus().state)
        assertTrue(b.getStatus().message.contains("stream=off"))
        assertEquals(0, b.getStatus().detailCode)
        assertEquals(listOf("settings", "main", "status"), cb.notificationOrder)
        assertFalse(b.getSettingsValues().getBoolean("enable_stream"))
        assertEquals("off", b.getMainUiState().getString("kv_row1_value"))
    }

    @Test
    fun invalidSettings_reportsValidationError_andDoesNotMutateToggles() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        driveToRunning(b, cb)
        b.applySettings(Bundle().apply { putBoolean("bad", true) })
        assertEquals(1, cb.errors.size)
        assertEquals(PluginErrorCodes.VALIDATION_FAILED, cb.errors.single().code)
        assertTrue(b.getSettingsValues().getBoolean("enable_stream"))
    }

    @Test
    fun afterShutdown_applySettingsDoesNotMutateToggles() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        driveToRunning(b, cb)
        b.applySettings(Bundle().apply { putBoolean("enable_stream", true) })
        b.shutdownPlugin()
        cb.clearAll()
        b.applySettings(Bundle().apply { putBoolean("enable_stream", false) })
        assertTrue(b.getSettingsValues().getBoolean("enable_stream"))
        assertTrue(cb.notificationOrder.isEmpty())
        assertTrue(cb.errors.isEmpty())
    }

    @Test
    fun schema_exposes_all_settings_configurables_and_host_snapshot_is_reflected() {
        val (_, b) = newBinderPair()
        b.onHostSettingsChanged(
            HostSettingsParcel(
                revision = 7,
                hostApiVersion = 1,
                hostPackageName = "com.host.example",
                snapshotTimeUtcMillis = 123456789L,
                callsign = "TEST-01",
                team = "Cyan",
                role = "Leader",
                reportingIntervalSecs = 30,
                desiredReportingIntervalSecs = 15,
                takConnected = true,
                sitxConnected = false,
                cotConnected = true,
            ),
        )

        val schema = b.getSettingsSchema()
        val fieldIds = schema.fields.map { it.fieldId }
        assertTrue(fieldIds.containsAll(
            listOf(
                "enable_stream",
                "report_mode",
                "operator_label",
                "stream_interval_ms",
                "burst_window_secs",
                "fallback_mode",
                "offline_note",
                "host_callsign",
                "host_team",
                "host_role",
                "tak_connected",
                "sitx_connected",
                "cot_connected",
            ),
        ))

        val status = b.getStatus()
        assertTrue(status.message.contains("TEST-01"))
        assertTrue(status.message.contains("host="))

        val mainUi = b.getMainUiState()
        assertEquals("TEST-01", mainUi.getString("kv_row4_value"))
        assertEquals("CoT up", mainUi.getString("kv_row5_value"))

        val applyResult = b.applySettingsWithResult(
            Bundle().apply {
                putBoolean("enable_stream", false)
                putString("report_mode", "summary")
                putString("operator_label", "Alpha")
                putDouble("stream_interval_ms", 2500.0)
                putDouble("burst_window_secs", 10.0)
            },
            SettingsApplyMode.PARTIAL_PATCH,
        )
        assertTrue(applyResult.success)
        assertNotNull(applyResult.values)
    }

    @Test
    fun afterShutdown_startPlugin_lifecycleRemainsShutdown() {
        val (_, b) = newBinderPair()
        val cb = RecordingHostCallback()
        driveToRunning(b, cb)
        b.shutdownPlugin()
        b.startPlugin()
        assertEquals(PluginLifecycleState.SHUTDOWN, b.getStatus().state)
    }

    private class RecordingHostCallback : IWearTakHostCallback.Stub() {
        val notificationOrder = mutableListOf<String>()
        val errors = mutableListOf<PluginErrorParcel>()

        fun clearNotifications() {
            notificationOrder.clear()
        }

        fun clearAll() {
            notificationOrder.clear()
            errors.clear()
        }

        override fun onPluginSettingsValuesChanged() {
            notificationOrder += "settings"
        }

        override fun onPluginMainUiStateChanged() {
            notificationOrder += "main"
        }

        override fun onPluginStatusChanged(status: PluginStatusParcel?) {
            notificationOrder += "status"
        }

        override fun onPluginError(error: PluginErrorParcel) {
            errors += error
        }

        override fun onSensorEvent(event: SensorEventParcel?) = Unit
        override fun onSensorBatchEvent(events: MutableList<SensorEventParcel>?) = Unit
        override fun onCotReadyEvent(event: CotReadyEventParcel?) = Unit
        override fun onPluginSettingsSchemaChanged() = Unit
        override fun onPluginMainUiSchemaChanged() = Unit
        override fun onSharedBufferAvailable(buffer: SharedBufferParcel?) = Unit
    }

    private class RecordingLaceControl : ILaceControlV1.Stub() {
        var saved = LaceStateParcel(0, null, null, false, false, null)

        override fun read(): LaceResultParcel = LaceResultParcel(true, LaceResultCode.OK, saved)

        override fun save(expectedRevision: Long, mutationId: String, report: LaceReportParcel): LaceResultParcel {
            saved = LaceStateParcel(expectedRevision + 1, report, 123L, true, true, mutationId)
            return LaceResultParcel(true, LaceResultCode.OK, saved)
        }

        override fun reset(expectedRevision: Long, mutationId: String): LaceResultParcel {
            saved = LaceStateParcel(expectedRevision + 1, null, null, false, false, mutationId)
            return LaceResultParcel(true, LaceResultCode.OK, saved)
        }

        override fun setActive(expectedRevision: Long, mutationId: String, active: Boolean): LaceResultParcel {
            saved = LaceStateParcel(expectedRevision + 1, saved.report, saved.savedAtEpochMillis, active, active, mutationId)
            return LaceResultParcel(true, LaceResultCode.OK, saved)
        }
    }

    private class RecordingPluginControl(
        private val hostCapabilities: HostCapabilitiesParcel = HostCapabilitiesParcel(),
    ) : IWearTakPluginControl.Stub() {

        data class RegisterCall(val pluginId: String, val sensorKey: String, val rulesJson: String)

        val registerCalls = mutableListOf<RegisterCall>()
        val unregisterCalls = mutableListOf<Pair<String, String>>()
        val cotRequests = mutableListOf<CotRequestParcel>()
        val mapLayerControl = RecordingMapLayerControl()

        override fun requestCotDispatch(request: CotRequestParcel?) {
            if (request != null) cotRequests += request
        }

        override fun requestAlert(request: AlertRequestParcel?) = Unit

        override fun requestToast(request: ToastRequestParcel?) = Unit

        override fun requestMarkerPublish(marker: MarkerParcel?) = Unit

        override fun requestMarkerUpdate(marker: MarkerParcel?) = Unit

        override fun requestMarkerClear(marker: MarkerParcel?) = Unit

        override fun getDeviceStatus(): DeviceStatusParcel = DeviceStatusParcel(online = false)

        override fun registerCepRules(pluginId: String?, sensorKey: String?, rulesJson: String?) {
            if (pluginId != null && sensorKey != null && rulesJson != null) {
                registerCalls += RegisterCall(pluginId, sensorKey, rulesJson)
            }
        }

        override fun unregisterCepRules(pluginId: String?, sensorKey: String?) {
            if (pluginId != null && sensorKey != null) {
                unregisterCalls += pluginId to sensorKey
            }
        }

        override fun applyCepRuleEvent(event: com.weartak.plugin.sdk.model.CepRuleEventParcel?) = Unit

        override fun isCotConnected(): Boolean = false

        override fun getHostCapabilities(): HostCapabilitiesParcel = hostCapabilities

        override fun getMapLayerControl(): IWearTakMapLayerControl? = mapLayerControl
    }

    private class RecordingMapLayerControl : IWearTakMapLayerControl.Stub() {
        val commands = mutableListOf<MapLayerCommandParcel>()

        override fun isMapLayerSupported(): Boolean = true

        override fun applyLayerCommand(command: MapLayerCommandParcel?): Int {
            if (command != null) {
                commands += command
            }
            return 0
        }
    }
}
