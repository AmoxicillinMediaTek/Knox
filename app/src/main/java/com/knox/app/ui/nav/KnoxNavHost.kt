package com.knox.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.knox.app.AppContainer
import com.knox.app.ui.chat.ChatScreen
import com.knox.app.ui.settings.AlpineScreen
import com.knox.app.ui.settings.AppearanceScreen
import com.knox.app.ui.settings.DataControlsScreen
import com.knox.app.ui.settings.FontSizeScreen
import com.knox.app.ui.settings.LanguageScreen
import com.knox.app.ui.settings.PersonalizationScreen
import com.knox.app.ui.settings.ProvidersScreen
import com.knox.app.ui.settings.SettingsScreen

@Composable
fun KnoxNavHost(container: AppContainer) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = "chat") {
        composable("chat") {
            ChatScreen(
                container = container,
                onOpenSettings = { navController.navigate("settings") },
                onOpenProviders = { navController.navigate("settings/providers") },
            )
        }
        composable("settings") {
            SettingsScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenTab = { tab -> navController.navigate("settings/$tab") },
            )
        }
        composable("settings/providers") {
            ProvidersScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/linux") {
            AlpineScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/data") {
            DataControlsScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/language") {
            LanguageScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/appearance") {
            AppearanceScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/font") {
            FontSizeScreen(container = container, onBack = { navController.popBackStack() })
        }
        composable("settings/personalization") {
            PersonalizationScreen(container = container, onBack = { navController.popBackStack() })
        }
    }
}