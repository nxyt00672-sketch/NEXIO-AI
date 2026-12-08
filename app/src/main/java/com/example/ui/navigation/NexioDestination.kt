package com.example.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector

object NexioRoutes {
    const val ROUTE_HOME_HUB = "home_hub"
    const val ROUTE_VOICE_ASSISTANT = "voice_assistant"
    const val ROUTE_AUTOMATIONS = "automations"
    const val ROUTE_SETTINGS_API = "settings_api"
}

enum class NexioDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(
        route = NexioRoutes.ROUTE_HOME_HUB,
        label = "Home",
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_home_hub",
    ),
    ASSISTANT(
        route = NexioRoutes.ROUTE_VOICE_ASSISTANT,
        label = "Voice & 3D",
        selectedIcon = Icons.Filled.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_voice_assistant",
    ),
    AUTOMATIONS(
        route = NexioRoutes.ROUTE_AUTOMATIONS,
        label = "Tasks",
        selectedIcon = Icons.Filled.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "nav_automations",
    ),
    SETTINGS(
        route = NexioRoutes.ROUTE_SETTINGS_API,
        label = "Settings",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings_api",
    ),
}
