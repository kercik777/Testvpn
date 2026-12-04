package com.myappvpn.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.myappvpn.rawline.RawlineBridge
import com.myappvpn.security.ActivationManager
import com.myappvpn.ui.screens.ActivationScreen
import com.myappvpn.ui.screens.HomeScreen
import com.myappvpn.ui.screens.ServersScreen
import com.myappvpn.ui.theme.AetherBackground
import com.myappvpn.ui.theme.MyAppVPNTheme
import kotlinx.coroutines.delay

/**
 * The shell entry point (the only launcher activity). The Compose shell owns the
 * start of the app and the activation gate; all VPN work is done by the Rawline
 * engine through [RawlineBridge]. The full Rawline UI remains reachable from the
 * shell for profile editing and advanced settings.
 */
class MainActivity : ComponentActivity() {

    private val activationManager by lazy { ActivationManager(applicationContext) }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* notifications are optional, ignore result */ }

    override fun onStart() {
        super.onStart()
        RawlineBridge.connect(this)
    }

    override fun onStop() {
        RawlineBridge.disconnect(this)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            MyAppVPNTheme(darkTheme = dark) {
                ShellRoot(activationManager)
            }
        }
    }
}

private enum class ShellTab { HOME, SERVERS, MORE }

@Composable
private fun ShellRoot(activationManager: ActivationManager) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var activationAccess by remember { mutableStateOf(activationManager.access()) }
    DisposableEffect(lifecycleOwner, activationManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) activationAccess = activationManager.access()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(activationManager) {
        while (true) {
            delay(5_000L)
            activationAccess = activationManager.access()
        }
    }
    // Key expired or revoked while connected: stop the VPN (the start-side gate
    // in SagerNet.startService covers every later start attempt).
    LaunchedEffect(activationAccess) {
        if (activationAccess != ActivationManager.Access.ACTIVE &&
            RawlineBridge.serviceState.value.canStop
        ) {
            RawlineBridge.stop()
        }
    }

    if (activationAccess != ActivationManager.Access.ACTIVE) {
        ActivationScreen(
            manager = activationManager,
            access = activationAccess,
            onActivated = { activationAccess = activationManager.access() },
        )
        return
    }

    ShellMain(activationManager)
}

@Composable
private fun ShellMain(activationManager: ActivationManager) {
    var tab by remember { mutableStateOf(ShellTab.HOME) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == ShellTab.HOME,
                    onClick = { tab = ShellTab.HOME },
                    icon = { Text("⏻") },
                    label = { Text("Главная") },
                )
                NavigationBarItem(
                    selected = tab == ShellTab.SERVERS,
                    onClick = { tab = ShellTab.SERVERS },
                    icon = { Text("☰") },
                    label = { Text("Серверы") },
                )
                NavigationBarItem(
                    selected = tab == ShellTab.MORE,
                    onClick = { tab = ShellTab.MORE },
                    icon = { Text("⚙") },
                    label = { Text("Ещё") },
                )
            }
        }
    ) { padding ->
        when (tab) {
            ShellTab.HOME -> HomeScreen(
                onOpenServers = { tab = ShellTab.SERVERS },
                modifier = Modifier.padding(padding),
            )
            ShellTab.SERVERS -> ServersScreen(modifier = Modifier.padding(padding))
            ShellTab.MORE -> MoreScreen(activationManager, Modifier.padding(padding))
        }
    }
}

@Composable
private fun MoreScreen(activationManager: ActivationManager, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val info = remember { activationManager.activationInfo() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AetherBackground)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "MyAppVPN",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(12.dp))
        if (info != null) {
            val days = info.remainingMillis / 86_400_000L
            Text(
                text = "Ключ активен, осталось дней: $days",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(24.dp))
        }
        Button(
            onClick = {
                context.startActivity(
                    Intent().setClassName(context.packageName, "app.rawline.mobile.ui.MainActivity")
                )
            }
        ) {
            Text("Полное управление (Rawline)")
        }
    }
}
