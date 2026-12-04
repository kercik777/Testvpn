package com.myappvpn.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.rawline.mobile.bg.BaseService
import app.rawline.mobile.ui.VpnRequestActivity
import com.myappvpn.rawline.RawlineBridge
import com.myappvpn.ui.theme.AetherBackground

/**
 * Shell home screen on the Rawline engine (Phase 4.3): connection state, the big
 * connect/disconnect button and the auto-selector summary all come from
 * [RawlineBridge] — Rawline's own service, profile store and core auto-selector.
 */
@Composable
fun HomeScreen(
    onOpenServers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state by RawlineBridge.serviceState.collectAsState()
    val connectedName by RawlineBridge.connectedProfileName.collectAsState()
    val selectedId by RawlineBridge.selectedProfileId.collectAsState()
    val groups by RawlineBridge.groups.collectAsState()
    val auto by RawlineBridge.autoStatus.collectAsState()

    val selectedProfile = remember(groups, selectedId) {
        groups.asSequence().flatMap { it.profiles }.firstOrNull { it.id == selectedId }
    }

    var permissionDenied by remember { mutableStateOf(false) }
    val startLauncher = rememberLauncherForActivityResult(
        VpnRequestActivity.StartService()
    ) { denied -> if (denied) permissionDenied = true }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AetherBackground)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = when (state) {
                BaseService.State.Connected -> "Подключено"
                BaseService.State.Connecting -> "Подключение…"
                BaseService.State.Stopping -> "Отключение…"
                else -> "Отключено"
            },
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = connectedName ?: selectedProfile?.name ?: "Профиль не выбран",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(32.dp))

        Button(
            onClick = {
                permissionDenied = false
                if (state.canStop) RawlineBridge.stop() else startLauncher.launch(null)
            },
            enabled = state != BaseService.State.Stopping,
            modifier = Modifier.fillMaxWidth(0.7f),
        ) {
            Text(if (state.canStop) "Отключить" else "Подключить")
        }

        if (permissionDenied) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Разрешение на VPN не выдано",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (auto.active) {
            Spacer(Modifier.height(24.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = "Auto: ${auto.selectorName}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Текущий узел: ${auto.selectedName}\n" +
                            "Живых: ${auto.membersAlive} из ${auto.membersTotal}" +
                            if (auto.lastSwitchReason.isNotEmpty()) {
                                "\nПоследнее переключение: ${auto.lastSwitchReason}"
                            } else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { RawlineBridge.autoRecheck() }) {
                        Text("Перепроверить узлы")
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onOpenServers) {
            Text("Серверы")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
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
