package com.kudo.android

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.kudo.android.data.AppSettings
import com.kudo.android.data.DisplaySettings
import com.kudo.android.data.ThemeMode
import com.kudo.android.ui.account.SettingsScreen
import com.kudo.android.ui.theme.KudoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.util.UUID

class SavedLoginSettingsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun memoryIsOnByDefaultInSettingsAndTheChoiceSurvivesReopening() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "saved_login_settings_fixture_${UUID.randomUUID()}"
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(preferenceName, mode)
        }
        try {
            var store by mutableStateOf(AppSettings(context))
            assertTrue(DisplaySettings().rememberLoginCredentials)
            assertTrue(store.display.value.rememberLoginCredentials)
            compose.setContent {
                val settings by store.display.collectAsState()
                KudoTheme(settings) { SettingsScreen(settings, store::update, null, {}, {}, {}) }
            }
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("remember-login-credentials"))
            val control = compose.onNodeWithTag("remember-login-credentials")
            control.assertIsOn()
            compose.onNodeWithText("记住账号密码").assertIsDisplayed()
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(target.getExternalFilesDir(null), "login-memory-settings.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            } } finally { bitmap.recycle() }
            control.performClick().assertIsOff()
            compose.runOnIdle {
                store = AppSettings(context)
                assertFalse(store.display.value.rememberLoginCredentials)
                store.update(store.display.value.copy(theme = ThemeMode.DARK))
                store = AppSettings(context)
                assertFalse(store.display.value.rememberLoginCredentials)
            }
            control.assertIsOff().performClick().assertIsOn()
            compose.runOnIdle {
                store = AppSettings(context)
                assertTrue(store.display.value.rememberLoginCredentials)
            }
            control.assertIsOn()
        } finally { target.deleteSharedPreferences(preferenceName) }
    }
}
