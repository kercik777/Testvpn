package app.rawline.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.myappvpn.config.AppConfig
import com.myappvpn.security.ActivationManager

/**
 * The activation screen inside the Rawline UI (moved here with the old shell's
 * screen, minus its Compose implementation): device ID to send to the developer,
 * key entry with the full result reporting, clock-problem guidance and the
 * developer contacts. Shown by [ActivationPrompt] before the app can be used;
 * the VPN start itself stays gated in SagerNet.startService.
 */
class ActivationActivity : AppCompatActivity() {

    private val manager by lazy { ActivationManager(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (manager.access() == ActivationManager.Access.ACTIVE) {
            finish()
            return
        }
        buildContent(manager.access())
    }

    @Deprecated("Back closes the app while there is no active key")
    override fun onBackPressed() {
        finishAffinity()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildContent(access: ActivationManager.Access) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        fun add(view: android.view.View, topMargin: Int = 16) {
            root.addView(
                view,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { this.topMargin = dp(topMargin) },
            )
        }
        fun text(body: String, sizeSp: Float = 14f, bold: Boolean = false) = TextView(this).apply {
            text = body
            textSize = sizeSp
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

        add(text("Активация", 24f, bold = true), 0)

        val message = text("", 14f)
        when (access) {
            ActivationManager.Access.CLOCK_NOT_AUTOMATIC -> {
                add(text("Включите автоматическую дату и время, чтобы пользоваться приложением."))
                add(button("Открыть настройки даты и времени") {
                    runCatching { startActivity(Intent(Settings.ACTION_DATE_SETTINGS)) }
                })
            }
            ActivationManager.Access.CLOCK_MOVED_BACK -> {
                add(text("Обнаружен перевод системных часов назад. Включите автоматические дату, время и часовой пояс."))
                add(button("Открыть настройки даты и времени") {
                    runCatching { startActivity(Intent(Settings.ACTION_DATE_SETTINGS)) }
                })
            }
            ActivationManager.Access.EXPIRED -> {
                add(text("Срок действия ключа истёк. Обратитесь к разработчику за новым ключом."))
            }
            else -> Unit
        }

        if (access == ActivationManager.Access.NOT_ACTIVATED ||
            access == ActivationManager.Access.EXPIRED
        ) {
            add(text("ID устройства", 13f), 20)
            val deviceId = manager.deviceId()
            val idRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            idRow.addView(
                text(deviceId, 16f, bold = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            idRow.addView(button("Копировать") {
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("device id", deviceId))
            })
            add(idRow, 4)
            add(text("Отправьте этот код разработчику — он выдаст вам ключ активации."), 6)

            val input = EditText(this).apply {
                hint = "Ключ активации"
                minLines = 2
            }
            add(input, 20)
            add(button("Активировать") {
                val result = manager.activate(input.text.toString().trim())
                message.text = when (result) {
                    is ActivationManager.ActivationResult.Activated -> {
                        finish()
                        "Ключ активирован. Осталось ${result.daysRemaining} дн."
                    }
                    is ActivationManager.ActivationResult.AlreadyActive -> {
                        finish()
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
            })
            add(message, 10)
        }

        add(text("Связаться с разработчиком", 14f, bold = true), 24)
        add(contactButton("Telegram", AppConfig.Contacts.TELEGRAM), 8)
        add(contactButton("WhatsApp", AppConfig.Contacts.WHATSAPP), 8)
        add(contactButton("IMO", AppConfig.Contacts.IMO), 8)
        add(contactButton("Email", "mailto:${AppConfig.Contacts.EMAIL}"), 8)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun contactButton(label: String, target: String) = Button(this).apply {
        text = label
        setOnClickListener {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
            }
        }
    }
}
