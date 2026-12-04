package app.rawline.mobile.ui

import android.app.Activity
import android.content.Intent
import com.myappvpn.security.ActivationGate

/**
 * Key activation inside the Rawline UI: opens [ActivationActivity] on app start
 * while no active key is stored. The VPN itself is gated in
 * SagerNet.startService (ActivationGate), so the tunnel cannot be started from
 * any entry point until a valid key is entered.
 */
object ActivationPrompt {

    fun ensure(activity: Activity) {
        if (ActivationGate.isActive(activity)) return
        activity.startActivity(Intent(activity, ActivationActivity::class.java))
    }
}
