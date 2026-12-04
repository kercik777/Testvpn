package com.myappvpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.myappvpn.rawline.RawlineBridge
import com.myappvpn.ui.theme.AetherBackground

/**
 * Shell server list on the Rawline engine (Phase 4.3): groups and profiles come from
 * Rawline's ProfileManager/GroupRepo, selection writes DataStore.selectedProxy,
 * the ping button runs Rawline's URL test (TestSessionClient → ICoreService.startTest),
 * subscription add/refresh goes through CoreServiceClient. Profile editing stays in
 * the Rawline UI until the shell grows its own editors.
 */
@Composable
fun ServersScreen(modifier: Modifier = Modifier) {
    val groups by RawlineBridge.groups.collectAsState()
    val selectedId by RawlineBridge.selectedProfileId.collectAsState()
    val test by RawlineBridge.testState.collectAsState()
    var showSubscribe by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AetherBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Серверы",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Button(onClick = { showSubscribe = true }) {
                Text("＋ Подписка")
            }
        }

        if (test.running) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Проверка: ${test.done}/${test.total} · OK ${test.ok} · ошибок ${test.failed}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                TextButton(onClick = { RawlineBridge.stopTests() }) {
                    Text("Стоп")
                }
            }
        }

        if (groups.isEmpty()) {
            Text(
                text = "Нет профилей. Добавьте подписку или импортируйте профили в полном управлении Rawline.",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            groups.forEach { entry ->
                item(key = "group-${entry.group.id}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.group.name + if (entry.group.isSubscription) " · подписка" else "",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Row {
                            if (entry.group.isSubscription) {
                                TextButton(onClick = { RawlineBridge.refreshSubscription(entry.group.id) }) {
                                    Text("Обновить")
                                }
                            }
                            TextButton(onClick = { RawlineBridge.testGroup(entry.group.id) }) {
                                Text("Пинг")
                            }
                        }
                    }
                }
                items(entry.profiles, key = { it.id }) { profile ->
                    val selected = profile.id == selectedId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { RawlineBridge.selectProfile(profile.id) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = (if (selected) "● " else "○ ") +
                                    (profile.name?.takeIf { it.isNotBlank() } ?: profile.type),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = when {
                                    profile.latency > 0 -> "${profile.latency} мс"
                                    profile.latency == 0 -> "не проверен"
                                    else -> "недоступен"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                        val error = profile.testError
                        if (!error.isNullOrBlank()) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showSubscribe) {
        SubscribeDialog(
            onDismiss = { showSubscribe = false },
            onSubscribe = { url, name ->
                RawlineBridge.subscribe(url, name)
                showSubscribe = false
            },
        )
    }
}

@Composable
private fun SubscribeDialog(
    onDismiss: () -> Unit,
    onSubscribe: (String, String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая подписка") },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL подписки") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubscribe(url.trim(), name.trim()) },
                enabled = url.isNotBlank(),
            ) { Text("Добавить") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}
