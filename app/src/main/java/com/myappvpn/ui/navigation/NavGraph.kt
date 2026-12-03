package com.myappvpn.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.myappvpn.ui.screens.*
import com.myappvpn.security.ActivationManager

@Composable
fun AppNavGraph(navController: NavHostController, activationManager: ActivationManager) {
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route
    ) {
        composable(Screen.Home.route) {
            HomeScreen(
                onNavigateToServers = {
                    navController.navigate(Screen.Servers.route) { launchSingleTop = true }
                },
                onNavigateToHotspotSetup = {
                    navController.navigate(Screen.HotspotSetup.route) { launchSingleTop = true }
                },
                onNavigateToActivation = {
                    navController.navigate(Screen.Activation.route) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.Servers.route) {
            ServersScreen(
                onServerSelected = {
                    navController.popBackStack(Screen.Home.route, false)
                }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                onNavigateToSplitTunnel = {
                    navController.navigate(Screen.SplitTunnel.route) { launchSingleTop = true }
                },
                onNavigateToDns = {
                    navController.navigate(Screen.Dns.route) { launchSingleTop = true }
                },
                onNavigateToHotspotSetup = {
                    navController.navigate(Screen.HotspotSetup.route) { launchSingleTop = true }
                },
            )
        }

        composable(Screen.Dns.route) {
            DnsScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.SplitTunnel.route) {
            SplitTunnelScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Activation.route) {
            ActivationScreen(
                manager = activationManager,
                access = activationManager.access(),
                onActivated = { navController.popBackStack(Screen.Home.route, inclusive = false) },
                onBack = { navController.popBackStack() },
            )
        }

        composable(Screen.HotspotSetup.route) {
            HotspotSetupScreen(
                onBack = { navController.popBackStack() }
            )
        }
    }
}
