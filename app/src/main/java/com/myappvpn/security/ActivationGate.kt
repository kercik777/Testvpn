package com.myappvpn.security

import android.content.Context

/**
 * The single activation check used at the VPN start point (SagerNet.startService):
 * without an active key the VPN service is never started, no matter which entry
 * point (shell, tile, shortcut, boot) asked for it.
 */
object ActivationGate {
    fun isActive(context: Context): Boolean =
        ActivationManager(context.applicationContext).access() == ActivationManager.Access.ACTIVE
}
