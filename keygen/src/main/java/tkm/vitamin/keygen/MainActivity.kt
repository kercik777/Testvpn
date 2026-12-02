package tkm.vitamin.keygen

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vault = KeyVault(applicationContext)
        setContent { MaterialTheme { KeyGenScreen(vault) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyGenScreen(vault: KeyVault) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("keygen_history", android.content.Context.MODE_PRIVATE) }

    var hasKey by remember { mutableStateOf(vault.hasKey()) }
    var publicKey by remember { mutableStateOf(vault.publicKeyBase64().orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    var androidId by rememberSaveable { mutableStateOf("") }
    var expiresOn by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(1).toString()) }
    var activateUntil by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(30).toString()) }
    var durationHours by rememberSaveable { mutableStateOf(0) }
    var generatedToken by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var recipientName by rememberSaveable { mutableStateOf("") }
    var editingEntry by remember { mutableStateOf<KeyVault.HistoryEntry?>(null) }
    val history = remember { mutableStateListOf<KeyVault.HistoryEntry>().apply { addAll(readHistory(prefs)) } }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val secret = password.toCharArray()
            val backupHistory = history.toList()
            scope.launch {
                try {
                    runCatching {
                        val bytes = withContext(Dispatchers.IO) { vault.backupBytes(secret, backupHistory) }
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Не удалось открыть файл")
                    }
                        .onSuccess { status = "Зашифрованная резервная копия с историей сохранена." }
                        .onFailure { status = "Экспорт не выполнен: ${it.message.orEmpty()}" }
                } finally {
                    secret.fill('\u0000')
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var total = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 64 * 1024) { "Файл резервной копии слишком большой" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: error("Не удалось прочитать файл")
            }
                .onSuccess { importBytes = it; status = "Введите пароль резервной копии и нажмите «Импортировать»." }
                .onFailure { status = "Импорт не выполнен: ${it.message.orEmpty()}" }
        }
    }

    val datePicker: (String) -> Unit = { field ->
        val initial = runCatching {
            LocalDate.parse(if (field == "expires") expiresOn else activateUntil)
        }.getOrDefault(LocalDate.now())
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val selected = LocalDate.of(year, month + 1, day).toString()
                if (field == "expires") expiresOn = selected else activateUntil = selected
            },
            initial.year,
            initial.monthValue - 1,
            initial.dayOfMonth,
        ).show()
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("MyVpn KeyGen", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Административный генератор. Приватный ключ хранится только в зашифрованном виде на этом устройстве.", color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (!hasKey) {
                Text("Создайте пару P-256. Приватный ключ будет зашифрован Android Keystore; пароль для создания и выпуска ключей не нужен.")
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { vault.create() } }
                                .onSuccess { publicKey = it; hasKey = true; status = "Пара создана и защищена Android Keystore." }
                                .onFailure { status = it.message.orEmpty() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Создать пару ключей") }
                Button(
                    onClick = { importLauncher.launch(arrayOf("application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Восстановить из бэкапа") }
                if (importBytes != null) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль резервной копии") },
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (passwordVisible) "Скрыть пароль" else "Показать пароль")
                            }
                        },
                    )
                    Button(
                        onClick = {
                            val bytes = importBytes ?: return@Button
                            val secret = password.toCharArray()
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { vault.importBackup(bytes, secret) } }
                                    .onSuccess { material ->
                                        publicKey = material.publicKeyBase64
                                        hasKey = true
                                        importBytes = null
                                        history.clear(); history.addAll(material.history)
                                        saveHistory(prefs, history)
                                        status = "Резервная копия с историей проверена и импортирована."
                                    }
                                    .onFailure { status = "Не удалось импортировать: ${it.message.orEmpty()}" }
                                secret.fill('\u0000')
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = password.length >= 10,
                    ) { Text("Импортировать выбранную копию") }
                }
            } else {
                Text("Публичный ключ Base64 (вставьте его в AppConfig.kt основного приложения):", fontWeight = FontWeight.SemiBold)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(publicKey, modifier = Modifier.padding(14.dp), fontSize = 12.sp)
                }
                Button(onClick = { clipboard.setText(AnnotatedString(publicKey)); status = "Публичный ключ скопирован." }, modifier = Modifier.fillMaxWidth()) {
                    Text("Копировать публичный ключ")
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Пароль бэкапа / импорта") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "Скрыть пароль" else "Показать пароль")
                        }
                    },
                )
                if (vault.needsLegacyPassword()) {
                    Text("Это хранилище создано старой версией. Введите его старый пароль один раз при выпуске или экспорте — ключ будет перенесён под защиту Android Keystore.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { exportLauncher.launch("myvpn-key-backup.mvk") }, modifier = Modifier.weight(1f), enabled = password.length >= 10) { Text("Экспорт бэкапа") }
                    Button(onClick = { importLauncher.launch(arrayOf("application/octet-stream", "*/*")) }, modifier = Modifier.weight(1f)) { Text("Импорт бэкапа") }
                }
                if (importBytes != null) {
                    Button(
                        onClick = {
                            val bytes = importBytes ?: return@Button
                            val secret = password.toCharArray()
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { vault.importBackup(bytes, secret) } }
                                    .onSuccess { material ->
                                        publicKey = material.publicKeyBase64
                                        hasKey = true
                                        importBytes = null
                                        history.clear(); history.addAll(material.history)
                                        saveHistory(prefs, history)
                                        status = "Резервная копия с историей проверена и импортирована."
                                    }
                                    .onFailure { status = "Не удалось импортировать: ${it.message.orEmpty()}" }
                                secret.fill('\u0000')
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = password.length >= 10,
                    ) { Text("Импортировать выбранную копию") }
                }

                Spacer(Modifier.height(4.dp))
                Text("Выпуск ключа", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                OutlinedTextField(
                    value = recipientName,
                    onValueChange = { recipientName = it },
                    label = { Text("Имя или название (например, Мама)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = androidId,
                    onValueChange = { androidId = it },
                    label = { Text("Android ID клиента") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    trailingIcon = {
                        Button(onClick = {
                            androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
                        }) { Text("Мой ID") }
                    },
                )
                Text("Срок действия ключа", fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0, 1, 3, 5, 10).forEach { hours ->
                        androidx.compose.material3.FilterChip(
                            selected = durationHours == hours,
                            onClick = { durationHours = hours },
                            label = { Text(if (hours == 0) "По дате" else "$hours ч.") },
                        )
                    }
                }
                if (durationHours == 0) {
                    DateField("Дата окончания", expiresOn) { datePicker("expires") }
                    DateField("Активировать до", activateUntil) { datePicker("activate") }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(30L, 60L, 90L, 180L, 365L).forEach { days ->
                            Button(onClick = { expiresOn = LocalDate.now().plusDays(days).toString() }) {
                                Text(when (days) { 30L -> "1 мес."; 60L -> "2 мес."; 90L -> "3 мес."; 180L -> "6 мес."; else -> "1 год" })
                            }
                        }
                    }
                } else {
                    Text("Ключ действует $durationHours ч. с момента активации.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(
                    onClick = {
                        val secret = password.toCharArray()
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val createdAt = System.currentTimeMillis()
                                    val exp = if (durationHours > 0) {
                                        createdAt + durationHours * 60L * 60L * 1000L
                                    } else endOfDay(expiresOn)
                                    val activationDeadline = endOfDay(activateUntil)
                                    val token = vault.issue(secret, androidId, exp, activationDeadline, createdAt)
                                    token to createdAt
                                }
                            }.onSuccess { (token, issuedAt) ->
                                generatedToken = token
                                history.add(0, KeyVault.HistoryEntry(
                                    id = java.util.UUID.randomUUID().toString(),
                                    label = recipientName.trim().ifBlank { androidId.trim() },
                                    note = "",
                                    androidId = androidId.trim(),
                                    expiresOn = if (durationHours > 0) "через $durationHours ч." else expiresOn,
                                    token = token,
                                    issuedAt = issuedAt,
                                ))
                                while (history.size > 100) history.removeAt(history.lastIndex)
                                saveHistory(prefs, history)
                                status = "Ключ создан. Он привязан к указанному Android ID."
                            }.onFailure {
                                status = if (vault.needsLegacyPassword() && password.length < 10)
                                    "Для переноса старого хранилища введите его пароль один раз."
                                else "Не удалось создать ключ: ${it.message.orEmpty()}"
                            }
                            secret.fill('\u0000')
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = androidId.isNotBlank(),
                ) { Text("Сгенерировать ключ") }

                if (generatedToken.isNotBlank()) {
                    Text("Готовый ключ", fontWeight = FontWeight.SemiBold)
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Text(generatedToken, modifier = Modifier.padding(14.dp), fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { clipboard.setText(AnnotatedString(generatedToken)); status = "Ключ скопирован." }, modifier = Modifier.weight(1f)) { Text("Копировать") }
                        Button(onClick = {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, generatedToken)
                            }, "Поделиться ключом"))
                        }, modifier = Modifier.weight(1f)) { Text("Поделиться") }
                    }
                }

                if (history.isNotEmpty()) {
                    Text("История выдачи", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    history.forEachIndexed { index, entry ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(entry.label, fontWeight = FontWeight.SemiBold)
                                val expiryLabel = when {
                                    entry.expiresOn.startsWith("через") -> entry.expiresOn
                                    entry.expiresOn.isNotBlank() -> "до ${entry.expiresOn}"
                                    else -> ""
                                }
                                Text(listOf(entry.androidId.ifBlank { "ID старой записи" }, expiryLabel).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp)
                                if (entry.note.isNotBlank()) Text("Заметка: ${entry.note}", fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (entry.token.isNotBlank()) TextButton(onClick = {
                                        clipboard.setText(AnnotatedString(entry.token)); status = "Ключ скопирован из истории."
                                    }) { Text("Копировать ключ") }
                                    TextButton(onClick = { editingEntry = entry }) { Text("Изменить") }
                                    TextButton(onClick = {
                                        history.removeAt(index); saveHistory(prefs, history); status = "Запись удалена."
                                    }) { Text("Удалить") }
                                }
                            }
                        }
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
            editingEntry?.let { entry ->
                var editLabel by remember(entry.id) { mutableStateOf(entry.label) }
                var editNote by remember(entry.id) { mutableStateOf(entry.note) }
                AlertDialog(
                    onDismissRequest = { editingEntry = null },
                    title = { Text("Редактировать запись") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = editLabel, onValueChange = { editLabel = it }, label = { Text("Имя / название") })
                            OutlinedTextField(value = editNote, onValueChange = { editNote = it }, label = { Text("Заметка") })
                        }
                    },
                    confirmButton = { TextButton(onClick = {
                        val index = history.indexOfFirst { it.id == entry.id }
                        if (index >= 0) {
                            history[index] = entry.copy(label = editLabel.trim(), note = editNote.trim())
                            saveHistory(prefs, history)
                        }
                        editingEntry = null
                    }) { Text("Сохранить") } },
                    dismissButton = { TextButton(onClick = { editingEntry = null }) { Text("Отмена") } },
                )
            }
        }
    }
}

@Composable
private fun DateField(label: String, date: String, onPick: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(value = date, onValueChange = {}, label = { Text(label) }, readOnly = true, modifier = Modifier.weight(1f))
        Button(onClick = onPick) { Text("Дата") }
    }
}

private fun endOfDay(date: String): Long =
    LocalDate.parse(date).plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1

private fun readHistory(prefs: android.content.SharedPreferences): List<KeyVault.HistoryEntry> = runCatching {
    val array = JSONArray(prefs.getString("issued_history", "[]"))
    (0 until array.length()).map { index ->
        val item = array.get(index)
        if (item is JSONObject) KeyVault.HistoryEntry(
            id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
            label = item.optString("label"),
            note = item.optString("note"),
            androidId = item.optString("androidId"),
            expiresOn = item.optString("expiresOn"),
            token = item.optString("token"),
            issuedAt = item.optLong("issuedAt"),
        ) else KeyVault.HistoryEntry(
            id = java.util.UUID.randomUUID().toString(),
            label = item.toString(), note = "", androidId = "", expiresOn = "", token = "", issuedAt = 0L,
        )
    }
}.getOrDefault(emptyList())

private fun saveHistory(prefs: android.content.SharedPreferences, history: List<KeyVault.HistoryEntry>) {
    val array = JSONArray()
    history.forEach { item ->
        array.put(JSONObject()
            .put("id", item.id)
            .put("label", item.label)
            .put("note", item.note)
            .put("androidId", item.androidId)
            .put("expiresOn", item.expiresOn)
            .put("token", item.token)
            .put("issuedAt", item.issuedAt))
    }
    prefs.edit().putString("issued_history", array.toString()).apply()
}
