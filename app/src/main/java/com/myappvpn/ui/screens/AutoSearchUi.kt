package com.myappvpn.ui.screens

import com.myappvpn.service.AppPathHealth
import com.myappvpn.service.VpnState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Pure helpers (unit-tested) for the Home "searching / nothing found" states of Auto. */
object AutoSearchUi {

    /** What the mode card shows under the info row about the apps' path. */
    enum class Banner { NONE, SEARCHING, EXHAUSTED, NO_INTERNET }

    private val sessionStates = setOf(VpnState.CONNECTING, VpnState.CONNECTED, VpnState.BLOCKED)

    fun banner(vpnState: VpnState, health: AppPathHealth, switching: Boolean): Banner = when {
        switching || vpnState !in sessionStates -> Banner.NONE
        health is AppPathHealth.SEARCHING -> Banner.SEARCHING
        health is AppPathHealth.EXHAUSTED -> Banner.EXHAUSTED
        vpnState == VpnState.CONNECTED && health == AppPathHealth.NO_INTERNET -> Banner.NO_INTERNET
        else -> Banner.NONE
    }

    /**
     * Health value the Home status line should render for the current session state.
     *
     * SEARCHING / EXHAUSTED are collapsed to counter-less sentinels (their counters live in
     * the mode card, so the status line does not re-animate on every checked server). A
     * verified OK must stay OK: collapsing it to UNKNOWN made the status line keep saying
     * "internet access is unverified" (amber) after the service had already published OK.
     * UNKNOWN itself stays UNKNOWN — it is the only state that means "not checked".
     */
    fun statusHealth(vpnState: VpnState, health: AppPathHealth, switching: Boolean): AppPathHealth = when {
        banner(vpnState, health, switching) == Banner.SEARCHING -> AppPathHealth.SEARCHING(0, 0)
        banner(vpnState, health, switching) == Banner.EXHAUSTED -> AppPathHealth.EXHAUSTED(0L)
        vpnState == VpnState.CONNECTING && health == AppPathHealth.CHECKING -> AppPathHealth.CHECKING
        vpnState == VpnState.CONNECTED && (
            health == AppPathHealth.CHECKING || health == AppPathHealth.OK ||
                health == AppPathHealth.PARTIAL ||
                health == AppPathHealth.NO_INTERNET || health == AppPathHealth.DNS_ISSUE
            ) -> health
        else -> AppPathHealth.UNKNOWN
    }

    /** "checked N of M" with sane numbers: total ≥ 0, 0 ≤ tried ≤ total. */
    fun progress(s: AppPathHealth.SEARCHING): Pair<Int, Int> {
        val total = s.total.coerceAtLeast(0)
        return s.tried.coerceIn(0, total) to total
    }

    /**
     * Wall-clock time of the next automatic retry ("14:05" / "2:05 PM"), or null when it is
     * already due (the UI then says "retrying…" instead of a time in the past).
     */
    fun retryClock(
        atMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        is24h: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (atMs <= nowMs) return null
        val pattern = if (is24h) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(atMs).atZone(zone))
    }
}
