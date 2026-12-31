package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.map.GeoJsonMapLoader
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MapAndAppRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `manifest has no internet or location permissions and app name is Najm`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("نجم", context.getString(R.string.app_name))

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse("INTERNET must not be requested", perms.contains(Manifest.permission.INTERNET))
        assertFalse("FINE_LOCATION must not be requested", perms.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertFalse("COARSE_LOCATION must not be requested", perms.contains(Manifest.permission.ACCESS_COARSE_LOCATION))
        assertTrue("CAMERA permission expected", perms.contains(Manifest.permission.CAMERA))
    }

    @Test
    fun `bundled Natural Earth GeoJSON files load and find nearest city`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mapData = GeoJsonMapLoader.loadFromAssets(context)
        assertTrue("Expected > 150 countries, got ${mapData.countries.size}", mapData.countries.size > 150)
        assertTrue("Expected > 500 cities, got ${mapData.cities.size}", mapData.cities.size > 500)
        assertTrue("Expected Arabic country names", mapData.countries.any { it.nameAr.contains("السعودية") || it.nameAr.contains("مصر") || it.nameAr.contains("اليمن") })

        // Query near Riyadh (24.7136, 46.6753)
        val nearest = mapData.findNearestCity(24.7136, 46.6753)
        assertNotNull(nearest)
        assertTrue("Nearest city to Riyadh should be within 50 km, got ${nearest!!.distanceKm}", nearest.distanceKm < 50.0)
    }

    @Test
    fun `navigate across all six Arabic screens and toggle night vision`() {
        composeRule.setContent {
            NajmApp()
        }
        composeRule.waitForIdle()

        // Screen 1: الرصد
        composeRule.onNodeWithText("الرصد الفلكي").assertIsDisplayed()

        // Screen 2: النتيجة
        composeRule.onNodeWithTag("nav_result").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("لا توجد نتيجة رصد بعد").assertIsDisplayed()

        // Screen 3: الخريطة
        composeRule.onNodeWithTag("nav_map").performClick()
        composeRule.waitForIdle()

        // Screen 4: المعايرة
        composeRule.onNodeWithTag("nav_calibration").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("معايرة العدسة والحساس").assertIsDisplayed()

        // Screen 5: السجل
        composeRule.onNodeWithTag("nav_history").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("السجل فارغ").assertIsDisplayed()

        // Screen 6: الإعدادات + David Nash credit + Red Night Vision toggle
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("الإعدادات وحول التطبيق").assertIsDisplayed()
        composeRule.onNodeWithTag("red_night_vision_switch").performClick()
        composeRule.waitForIdle()
    }
}
