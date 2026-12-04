package app.rawline.mobile.ui

import android.app.Activity
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.myappvpn.security.ActivationGate
import com.myappvpn.security.ActivationManager

/**
 * Key activation inside the Rawline UI: shown on app start while no active key is
 * stored. The VPN itself is gated in SagerNet.startService (ActivationGate), so the
 * tunnel cannot be started from any entry point until a valid key is entered here.
 */
object ActivationPrompt {

    fun ensure(activity: Activity) {
        if (ActivationGate.isActive(activity)) return
        show(activity)
    }

    private fun show(activity: Activity) {
        val manager = ActivationManager(activity.applicationContext)
        val input = EditText(activity).apply {
            hint = "Ключ активации"
            isSingleLine = false
            minLines = 3
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Активация")
            .setMessage("Введите ключ активации, чтобы пользоваться приложением.")
            .setView(container)
            .setCancelable(false)
            .setPositiveButton("Активировать", null)
            .setNegativeButton("Выход") { _, _ -> activity.finish() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                when (manager.activate(input.text.toString().trim())) {
                    is ActivationManager.ActivationResult.Activated,
                    is ActivationManager.ActivationResult.AlreadyActive -> dialog.dismiss()
                    else -> input.error = "Недействительный ключ"
                }
            }
        }
        dialog.show()
    }
}
