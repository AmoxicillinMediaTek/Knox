package com.knox.app.ui.nav

import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.knox.app.AppContainer
import com.knox.app.ui.chat.ChatScreen
import com.knox.app.ui.settings.AlpineScreen
import com.knox.app.ui.settings.AppearanceScreen
import com.knox.app.ui.settings.DataControlsScreen
import com.knox.app.ui.settings.FontSizeScreen
import com.knox.app.ui.settings.LanguageScreen
import com.knox.app.ui.settings.LocalModelsScreen
import com.knox.app.ui.settings.PersonalizationScreen
import com.knox.app.ui.settings.ProvidersScreen
import com.knox.app.ui.settings.SettingsScreen
import com.knox.app.ui.settings.ThirdPartyProvidersScreen
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.viewer.FileViewerScreen

private const val FADE_MS = 150
private const val TAG = "KnoxNav"

private const val ROUTE_CHAT = "chat"
private const val ROUTE_SETTINGS = "settings"

/**
 * The only way screens leave the back stack. A tap is ignored unless the
 * current destination is actually RESUMED (so taps during a transition cannot
 * pop twice) and there is a previous destination to return to (so the start
 * destination is never popped, which would leave an empty NavHost).
 */
fun safePop(navController: NavController) {
    val entry = navController.currentBackStackEntry
    val state = entry?.lifecycle?.currentState
    if (state != Lifecycle.State.RESUMED) {
        Log.w(TAG, "Ignored back tap: ${entry?.destination?.route} is $state")
        return
    }
    if (navController.previousBackStackEntry == null) {
        Log.w(TAG, "Ignored back tap: already at the start destination")
        return
    }
    if (!navController.popBackStack()) {
        Log.w(TAG, "Ignored back tap: popBackStack returned false")
    }
}

@Composable
fun KnoxNavHost(
    container: AppContainer,
    drawerState: KnoxDrawerState,
    drawerWidth: Dp,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val currentEntry by navController.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route

    // A drawer must never stay half-open across a route change, otherwise the
    // next screen can be shifted off-screen by a stale offset.
    LaunchedEffect(route) {
        drawerState.snapClosed()
    }

    // System Back closes the drawer first; the default NavHost handling is used
    // otherwise. Inner chat layers (sheet, selection, edit) register their own
    // BackHandler later in the tree and win while they are active. The drawer
    // also keeps Back while it is still sliding shut, so a second Back press
    // during that animation can never close the app.
    BackHandler(enabled = drawerState.target > 0.01f || drawerState.progress > 0.001f) {
        drawerState.close(scope)
    }

    // A stable callback keeps every file card and diff Open button from being
    // re-created on unrelated recompositions.
    val openViewer: (Long, String) -> Unit = remember(navController) {
        { chatId, path ->
            navController.navigate("file/$chatId/${Uri.encode(path)}") {
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_CHAT,
        modifier = Modifier.fillMaxSize().background(KnoxTheme.colors.background),
        enterTransition = { fadeIn(tween(FADE_MS)) },
        exitTransition = { fadeOut(tween(FADE_MS)) },
        popEnterTransition = { fadeIn(tween(FADE_MS)) },
        popExitTransition = { fadeOut(tween(FADE_MS)) },
    ) {
        composable(ROUTE_CHAT) {
            ChatScreen(
                container = container,
                drawerState = drawerState,
                drawerWidth = drawerWidth,
                isStartDestination = navController.previousBackStackEntry == null,
                onOpenSettings = {
                    navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                },
                onOpenProviders = {
                    navController.navigate("$ROUTE_SETTINGS/providers") { launchSingleTop = true }
                },
                onOpenThirdPartyProviders = {
                    navController.navigate("$ROUTE_SETTINGS/providers/third-party") {
                        launchSingleTop = true
                    }
                },
                onOpenLocalModels = {
                    navController.navigate("$ROUTE_SETTINGS/providers/local") {
                        launchSingleTop = true
                    }
                },
                onOpenFile = openViewer,
            )
        }
        composable(
            route = "file/{chatId}/{path}",
            arguments = listOf(
                navArgument("chatId") { type = NavType.LongType },
                navArgument("path") { type = NavType.StringType },
            ),
        ) { entry ->
            val chatId = entry.arguments?.getLong("chatId") ?: 0L
            val encodedPath = entry.arguments?.getString("path").orEmpty()
            val path = runCatching { Uri.decode(encodedPath) }.getOrDefault(encodedPath)
            FileViewerScreen(
                container = container,
                chatId = chatId,
                path = path,
                onBack = { safePop(navController) },
            )
        }
        composable(ROUTE_SETTINGS) {
            SettingsScreen(
                container = container,
                onBack = { safePop(navController) },
                onOpenTab = { tab ->
                    navController.navigate("$ROUTE_SETTINGS/$tab") { launchSingleTop = true }
                },
            )
        }
        composable("$ROUTE_SETTINGS/providers") {
            ProvidersScreen(
                container = container,
                onBack = { safePop(navController) },
                onOpenThirdParty = {
                    navController.navigate("$ROUTE_SETTINGS/providers/third-party") {
                        launchSingleTop = true
                    }
                },
                onOpenLocal = {
                    navController.navigate("$ROUTE_SETTINGS/providers/local") {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable("$ROUTE_SETTINGS/providers/third-party") {
            ThirdPartyProvidersScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/providers/local") {
            LocalModelsScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/linux") {
            AlpineScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/data") {
            DataControlsScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/language") {
            LanguageScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/appearance") {
            AppearanceScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/font") {
            FontSizeScreen(container = container, onBack = { safePop(navController) })
        }
        composable("$ROUTE_SETTINGS/personalization") {
            PersonalizationScreen(container = container, onBack = { safePop(navController) })
        }
    }
}
