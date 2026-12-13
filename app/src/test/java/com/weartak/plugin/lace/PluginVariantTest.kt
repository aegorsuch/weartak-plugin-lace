package com.weartak.plugin.lace

import android.content.ComponentName
import android.content.pm.PackageManager
import com.weartak.plugin.lace.host.LacePluginBinder
import com.weartak.plugin.lace.host.LacePluginRuntime
import com.weartak.plugin.lace.host.LacePluginService
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleMachine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginVariantTest {
    @After
    fun tearDown() {
        LacePluginRuntime.resetForTests()
    }

    @Test
    fun service_hasNoMenuSubtitle() {
        val context = RuntimeEnvironment.getApplication()
        val service = context.packageManager.getServiceInfo(
            ComponentName(context, LacePluginService::class.java), PackageManager.GET_META_DATA,
        )
        assertNull(service.metaData?.getString("com.weartak.plugin.MENU_SUBTITLE"))
    }

    @Test
    fun devManifest_usesHostOwnedPermissionAndDistinctIdentity() {
        val context = RuntimeEnvironment.getApplication()
        val dev = BuildConfig.BUILD_TYPE == "dev"
        val expectedPermission = if (dev) {
            "com.weartak.wearos.dev.permission.BIND_PLUGIN"
        } else {
            "com.weartak.plugin.permission.BIND_PLUGIN"
        }
        val service = context.packageManager.getServiceInfo(
            ComponentName(context, LacePluginService::class.java), 0,
        )
        assertEquals(expectedPermission, service.permission)
        assertTrue(service.exported)
        val launcherLabel = if (dev) "WearTAK Plugin LACE Dev" else "WearTAK Plugin LACE"
        val activity = context.packageManager.getActivityInfo(
            ComponentName(context, LaceActivity::class.java), 0,
        )
        val pluginLabel = if (dev) "LACE Dev" else "LACE"
        assertEquals(pluginLabel, context.applicationInfo.loadLabel(context.packageManager).toString())
        assertEquals(launcherLabel, activity.loadLabel(context.packageManager).toString())
        assertEquals(
            if (dev) "com.weartak.plugin.lace.dev" else "com.weartak.plugin.lace",
            BuildConfig.APPLICATION_ID,
        )
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(info.requestedPermissions.orEmpty().contains("android.permission.INTERNET"))
        if (dev) {
            assertFalse(info.permissions.orEmpty().any { it.name == expectedPermission })
        } else {
            assertEquals(
                android.content.pm.PermissionInfo.PROTECTION_SIGNATURE,
                info.permissions.orEmpty().single { it.name == expectedPermission }.protectionLevel,
            )
        }
        assertEquals(BuildConfig.APPLICATION_ID, LacePluginBinder.DECLARED_PLUGIN_ID)
        val binder = LacePluginBinder(PluginLifecycleMachine())
        assertEquals(pluginLabel, binder.getPluginInfo().displayName)
    }
}
