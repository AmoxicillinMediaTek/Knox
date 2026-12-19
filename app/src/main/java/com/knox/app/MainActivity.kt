package com.knox.app

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.Appearance
import com.knox.app.ui.components.LocalOverlayPresence
import com.knox.app.ui.components.OverlayPresence
import com.knox.app.ui.nav.KnoxDrawerState
import com.knox.app.ui.nav.KnoxNavHost
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.LocalePreferences

class MainActivity : ComponentActivity() {

    private var appliedDarkTheme: Boolean? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocalePreferences.wrap(newBase, LocalePreferences.get(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as KnoxApp).container
        setContent {
            val settings by container.settingsRepository.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings())
            val darkTheme = when (settings.appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
            SideEffect { applySystemBars(darkTheme) }
            KnoxTheme(darkTheme = darkTheme, fontScale = settings.fontScale) {
                // Shared overlay presence: dialogs and sheets stay composed
                // while exiting, so this is true until the exit animation ends.
                val overlayPresence = remember { OverlayPresence() }
                CompositionLocalProvider(LocalOverlayPresence provides overlayPresence) {
                    // The drawer state lives above the NavHost so it is not
                    // recreated when the chat is replaced by Settings.
                    val drawerState = remember { KnoxDrawerState() }
                    BoxWithConstraints(
                        Modifier
                            .fillMaxSize()
                            .background(KnoxTheme.colors.background),
                    ) {
                        val drawerWidth = if (maxWidth > 0.dp) maxWidth * 0.64f else 0.dp
                        KnoxNavHost(
                            container = container,
                            drawerState = drawerState,
                            drawerWidth = drawerWidth,
                        )
                    }
                }
            }
        }
    }

    /**
     * Transparent system bars with icon colors chosen from the app's resolved
     * theme (not just the system theme). Re-applied whenever the theme changes.
     */
    private fun applySystemBars(dark: Boolean) {
        if (appliedDarkTheme == dark) return
        appliedDarkTheme = dark

        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (dark) {
            SystemBarStyle.dark(transparent)
        } else {
            SystemBarStyle.light(transparent, transparent)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep the 3-button bar from drawing a gray scrim over the app color.
            window.isNavigationBarContrastEnforced = false
        }

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
}
