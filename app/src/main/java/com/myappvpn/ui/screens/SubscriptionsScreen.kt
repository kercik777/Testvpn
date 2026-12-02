package com.myappvpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myappvpn.ui.theme.AetherBackground
import com.myappvpn.ui.theme.AetherPalette
import com.myappvpn.ui.theme.AetherSurface
import com.myappvpn.ui.theme.AetherTextPrimary
import com.myappvpn.ui.theme.AetherTextSecondary
import com.myappvpn.ui.viewmodel.SubscriptionsEvent
import com.myappvpn.ui.viewmodel.SubscriptionsViewModel
import kotlinx.coroutines.launch

/** Read-only status for the single server list compiled into the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    viewModel: SubscriptionsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val sources by viewModel.sources.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == SubscriptionsEvent.RefreshFailed) {
                snackbar.showSnackbar("Не удалось обновить список. Используются сохранённые серверы.")
            }
        }
    }

    Scaffold(
        containerColor = AetherBackground,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Список серверов", color = AetherTextPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = AetherTextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AetherBackground,
                    scrolledContainerColor = AetherSurface,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Встроенный список", color = AetherTextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Серверы обновляются автоматически. Ссылка задана в приложении и недоступна для изменения.",
                        color = AetherTextSecondary,
                        fontSize = 14.sp,
                    )
                    Text(
                        if (sources == null) "Загружаем настройки списка…" else "Источник: MyVpn",
                        color = AetherTextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
            item {
                Button(
                    onClick = {
                        viewModel.refreshNow()
                        scope.launch { snackbar.showSnackbar("Запрошено обновление серверов") }
                    },
                    enabled = !refreshing,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.height(20.dp),
                                color = AetherPalette.textPrimary,
                                strokeWidth = 2.dp,
                            )
                            Text("  Обновление…")
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = null)
                            Text("  Обновить список")
                        }
                    }
                }
            }
            item {
                Text(
                    "Если загрузка не удастся, приложение продолжит использовать последний успешно сохранённый список.",
                    color = AetherTextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
