package com.fcg.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ManifestAndLauncherTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun onlyMainActivityIsExportedAndItIsTheSingleLauncher() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES,
        )
        val exported = info.activities.orEmpty().filter { it.exported }
        assertThat(exported.map { it.name }).containsExactly(MainActivity::class.java.name)

        val launchers = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName),
            0,
        )
        assertThat(launchers.map { it.activityInfo.name }).containsExactly(MainActivity::class.java.name)
        assertThat(context.applicationInfo.icon).isNotEqualTo(0)
        assertThat(launchers.single().loadIcon(context.packageManager)).isNotNull()
        assertThat(launchers.single().loadLabel(context.packageManager).toString())
            .isEqualTo("Free Cloud Gallery")

        // No deep links or other implicit entry points are registered.
        val view = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.invalid/")).setPackage(context.packageName),
            0,
        )
        assertThat(view).isEmpty()
        val send = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_SEND).setType("image/*").setPackage(context.packageName),
            0,
        )
        assertThat(send).isEmpty()
    }

    @Test
    fun manifestRequestsOnlyScopedMediaPermissionsAndDisablesBackupAndCleartext() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertThat(permissions).containsAtLeast(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.USE_BIOMETRIC,
        )
        assertThat(permissions).doesNotContain(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertThat(permissions).doesNotContain(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        assertThat(permissions).doesNotContain(Manifest.permission.ACCESS_MEDIA_LOCATION)
        assertThat(permissions).doesNotContain(Manifest.permission.USE_FINGERPRINT)
        assertThat(permissions).doesNotContain("android.permission.POST_NOTIFICATIONS")
        assertThat(permissions).doesNotContain("com.google.android.gms.permission.AD_ID")

        val app = context.applicationInfo
        assertThat(app.flags and ApplicationInfo.FLAG_ALLOW_BACKUP).isEqualTo(0)
        assertThat(app.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC).isEqualTo(0)
    }

    @Test
    @Config(sdk = [31])
    fun legacyApiMediaPermissionIsScopedToAndroid12AndBelow() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertThat(permissions).containsAtLeast(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
        )
        assertThat(permissions).doesNotContain(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertThat(permissions).doesNotContain(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        assertThat(permissions).doesNotContain(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }
}
