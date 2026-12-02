package com.myappvpn.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myappvpn.config.AppConfig
import com.myappvpn.security.ActivationManager
import com.myappvpn.ui.theme.AetherBackground
import com.myappvpn.ui.theme.AetherCyan
import com.myappvpn.ui.theme.AetherTextPrimary
import com.myappvpn.ui.theme.AetherTextSecondary

@Composable
fun ActivationScreen(
    manager: ActivationManager,
    access: ActivationManager.Access,
    onActivated: () -> Unit,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var token by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(containerColor = AetherBackground) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (access == ActivationManager.Access.ACTIVE) {
                Button(onClick = onBack) { Text("← Вернуться в MyVpn") }
            }
            Text("Активация MyVpn", color = AetherTextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)

            when (access) {
                ActivationManager.Access.CLOCK_NOT_AUTOMATIC -> {
                    Text("Включите автоматическую дату и время, чтобы пользоваться приложением.", color = AetherTextSecondary)
                    Button(onClick = { context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS)) }) {
                        Text("Открыть настройки даты и времени")
                    }
                }
                ActivationManager.Access.CLOCK_MOVED_BACK -> {
                    Text("Обнаружен перевод системных часов назад. Включите автоматические дату, время и часовой пояс.", color = AetherTextSecondary)
                    Button(onClick = { context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS)) }) {
                        Text("Открыть настройки даты и времени")
                    }
                }
                ActivationManager.Access.EXPIRED -> {
                    Text("Срок действия ключа истёк. Обратитесь к разработчику за новым ключом.", color = AetherTextSecondary)
                }
                else -> Unit
            }

            if (access == ActivationManager.Access.NOT_ACTIVATED || access == ActivationManager.Access.EXPIRED) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("ID устройства", color = AetherTextSecondary, fontSize = 13.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(manager.deviceId(), modifier = Modifier.weight(1f), color = AetherTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Button(onClick = { clipboard.setText(AnnotatedString(manager.deviceId())) }) {
                                Text("Копировать")
                            }
                        }
                        Text("Отправьте этот код разработчику — он выдаст вам ключ активации.", color = AetherTextSecondary, fontSize = 14.sp)
                    }
                }

                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ключ активации") },
                    minLines = 2,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, keyboardType = KeyboardType.Ascii),
                )
                Button(
                    onClick = {
                        message = when (val result = manager.activate(token)) {
                            is ActivationManager.ActivationResult.Activated -> {
                                onActivated()
                                "Ключ активирован. Осталось ${result.daysRemaining} дн."
                            }
                            is ActivationManager.ActivationResult.AlreadyActive -> {
                                onActivated()
                                "Ключ уже активирован. Осталось ${result.daysRemaining} дн."
                            }
                            ActivationManager.ActivationResult.InvalidFormat -> "Неверный формат ключа."
                            ActivationManager.ActivationResult.InvalidSignature -> "Подпись ключа не прошла проверку."
                            ActivationManager.ActivationResult.WrongDevice -> "Ключ выпущен для другого устройства."
                            ActivationManager.ActivationResult.ActivationWindowExpired -> "Истёк срок, до которого ключ можно активировать."
                            ActivationManager.ActivationResult.KeyExpired -> "Срок действия этого ключа уже истёк."
                            ActivationManager.ActivationResult.ClockNotAutomatic -> "Сначала включите автоматические дату и время."
                            ActivationManager.ActivationResult.ClockMovedBack -> "Обнаружен перевод часов назад. Включите автоматические дату и время."
                            ActivationManager.ActivationResult.StorageError -> "Не удалось безопасно сохранить активацию. Попробуйте ещё раз."
                        }
                    },
                    enabled = token.isNotBlank() && access != ActivationManager.Access.CLOCK_NOT_AUTOMATIC &&
                        access != ActivationManager.Access.CLOCK_MOVED_BACK,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 14.dp),
                ) {
                    Text("Активировать")
                }
                message?.let { Text(it, color = AetherCyan, fontSize = 14.sp) }
            }

            Spacer(Modifier.height(4.dp))
            Text("Связаться с разработчиком", color = AetherTextPrimary, fontWeight = FontWeight.SemiBold)
            ContactButton("Telegram", AppConfig.Contacts.TELEGRAM)
            ContactButton("WhatsApp", AppConfig.Contacts.WHATSAPP)
            ContactButton("IMO", AppConfig.Contacts.IMO)
            ContactButton("Email", "mailto:${AppConfig.Contacts.EMAIL}")
        }
    }
}

@Composable
private fun ContactButton(label: String, target: String) {
    val context = LocalContext.current
    Button(
        onClick = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
        },
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 11.dp),
    ) {
        Text(label)
    }
}
