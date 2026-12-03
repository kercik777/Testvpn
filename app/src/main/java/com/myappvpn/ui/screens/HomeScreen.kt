package com.myappvpn.ui.screens

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myappvpn.R
import com.myappvpn.data.model.ServerProfile
import com.myappvpn.service.AppPathHealth
import com.myappvpn.service.AutoScanProgress
import com.myappvpn.service.VpnState
import com.myappvpn.ui.components.*
import com.myappvpn.ui.theme.*
import com.myappvpn.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    onNavigateToServers: () -> Unit,
    onNavigateToHotspotSetup: () -> Unit = {},
    onNavigateToActivation: () -> Unit = {},
) {
    val vpnState by viewModel.vpnState.collectAsStateWithLifecycle()
    val trafficStats by viewModel.trafficStats.collectAsStateWithLifecycle()
    val autoMode by viewModel.autoMode.collectAsStateWithLifecycle()
    val pinnedServer by viewModel.pinnedServer.collectAsStateWithLifecycle()
    val activeServer by viewModel.activeServer.collectAsStateWithLifecycle()
    val activationInfo by viewModel.activationInfo.collectAsStateWithLifecycle()
    var showRenewWarning by rememberSaveable { mutableStateOf(false) }
    val switching by viewModel.switching.collectAsStateWithLifecycle()
    val appPathHealth by viewModel.appPathHealth.collectAsStateWithLifecycle()
    val autoScanProgress by viewModel.autoScanProgress.collectAsStateWithLifecycle()
    val hotspotInfo by viewModel.hotspotInfo.collectAsStateWithLifecycle()
    // Last non-null value, so the banner keeps its content while the exit animation runs.
    var lastHotspotInfo by remember { mutableStateOf(hotspotInfo) }
    if (hotspotInfo != null && hotspotInfo != lastHotspotInfo) lastHotspotInfo = hotspotInfo
    val snackbarHostState = remember { SnackbarHostState() }

    // VPN permission launcher
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onVpnPermissionGranted()
        } else {
            viewModel.onVpnPermissionDenied()
        }
    }

    // Observe VPN permission needed
    LaunchedEffect(Unit) {
        viewModel.vpnPermissionNeeded.collectLatest { intent ->
            vpnPermissionLauncher.launch(intent)
        }
    }

    // Observe errors
    LaunchedEffect(Unit) {
        viewModel.error.collectLatest { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                snackbarHostState,
                modifier = Modifier.padding(bottom = LocalBottomBarPadding.current)
            )
        },
        containerColor = AetherBackground
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Scrollable: when connected (stats card + hotspot banner) the content is taller
            // than most phone screens, and without scroll the bottom part was unreachable.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(24.dp))

                // App title
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = AetherTextPrimary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )

                activationInfo?.let { info ->
                    Spacer(modifier = Modifier.height(12.dp))
                    ActivationStatusCard(
                        remainingMillis = info.remainingMillis,
                        progress = info.progress,
                        onActivate = { showRenewWarning = true },
                    )
                }
                if (showRenewWarning) {
                    val remainingText = activationInfo?.remainingMillis?.let(::formatRemainingTime).orEmpty()
                    AlertDialog(
                        onDismissRequest = { showRenewWarning = false },
                        title = { Text("Активировать новый ключ?") },
                        text = {
                            Text(
                                "Сейчас у вас ещё есть доступ: $remainingText. Новый ключ заменит текущий срок, " +
                                    "а оставшиеся дни не прибавятся к нему. Чтобы не потерять оплаченные дни, " +
                                    "рекомендуем дождаться окончания действующего ключа. Продолжить к активации?"
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showRenewWarning = false
                                onNavigateToActivation()
                            }) { Text("Перейти к активации") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRenewWarning = false }) { Text("Остаться в приложении") }
                        },
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Status text
                // App-path health refines CONNECTING/CONNECTED (including explicit DNS degradation).
                // SEARCHING's counters live in the mode card, so the
                // status line doesn't re-animate on every checked server.
                // Pure mapping (unit-tested): a verified OK stays OK — only a genuinely
                // unchecked route may render as "internet access is unverified".
                val statusHealth = AutoSearchUi.statusHealth(vpnState, appPathHealth, switching)
                AnimatedContent(
                    targetState = vpnState to statusHealth,
                    transitionSpec = {
                        fadeIn() + slideInVertically() togetherWith
                        fadeOut() + slideOutVertically()
                    },
                    label = "status",
                    modifier = Modifier.fillMaxWidth()
                ) { (state, health) ->
                    Text(
                        text = stringResource(
                            when {
                                health is AppPathHealth.SEARCHING -> R.string.home_status_connecting
                                health is AppPathHealth.EXHAUSTED -> R.string.home_status_exhausted
                                else -> when (state) {
                                VpnState.CONNECTED -> when (health) {
                                    AppPathHealth.CHECKING -> R.string.home_status_connected_checking
                                    AppPathHealth.PARTIAL -> R.string.home_status_partial
                                    AppPathHealth.NO_INTERNET -> R.string.home_status_no_internet
                                    AppPathHealth.DNS_ISSUE -> R.string.home_status_dns_issue
                                    AppPathHealth.UNKNOWN -> R.string.home_status_connected_unverified
                                    else -> R.string.home_status_connected
                                }
                                VpnState.CONNECTING -> if (health == AppPathHealth.CHECKING)
                                    R.string.home_status_checking else R.string.home_status_connecting
                                VpnState.DISCONNECTING -> R.string.home_status_disconnecting
                                VpnState.BLOCKED -> R.string.home_status_blocked
                                VpnState.ERROR -> R.string.home_status_error
                                else -> R.string.home_status_disconnected
                                }
                            }
                        ),
                        color = when (state) {
                            VpnState.CONNECTED -> if (health == AppPathHealth.NO_INTERNET || health == AppPathHealth.DNS_ISSUE ||
                                health == AppPathHealth.PARTIAL ||
                                health == AppPathHealth.UNKNOWN || health is AppPathHealth.SEARCHING ||
                                health is AppPathHealth.EXHAUSTED
                            ) AetherConnecting else AetherConnected
                            VpnState.CONNECTING -> AetherConnecting
                            VpnState.BLOCKED -> AetherConnecting
                            VpnState.ERROR -> AetherDisconnected
                            else -> AetherTextSecondary
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Mode card: Auto (balancer) by default, or the pinned manual server.
                ModeCard(
                    autoMode = autoMode,
                    pinnedServer = pinnedServer,
                    activeServer = activeServer,
                    vpnState = vpnState,
                    switching = switching,
                    appPathHealth = appPathHealth,
                    autoScanProgress = autoScanProgress,
                    onSelectAuto = { viewModel.setAuto() },
                    onSelectManual = {
                        val pin = pinnedServer
                        if (pin != null) viewModel.pin(pin) else onNavigateToServers()
                    },
                    onOpenServers = onNavigateToServers,
                    onRetryAuto = { viewModel.retryAuto() }
                )

                Spacer(modifier = Modifier.height(40.dp))

                // Single connect button — connects via balancer (Auto) or the pinned server.
                ConnectButton(
                    vpnState = vpnState,
                    onClick = { viewModel.onConnectClick() },
                    size = 180.dp
                )

                Spacer(modifier = Modifier.height(40.dp))

                // Speed indicators (visible when connected)
                AnimatedVisibility(
                    visible = vpnState == VpnState.CONNECTED,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            SpeedIndicator(
                                stats = trafficStats,
                                modifier = Modifier.fillMaxWidth()
                            )

                            HorizontalDivider(color = AetherDivider, thickness = 1.dp)

                            SessionStats(
                                stats = trafficStats,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // Hotspot sharing banner (visible when connected + hotspot sharing enabled)
                AnimatedVisibility(
                    visible = vpnState == VpnState.CONNECTED && hotspotInfo != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    val shown = lastHotspotInfo
                    Column {
                        Spacer(modifier = Modifier.height(12.dp))
                        HotspotBanner(
                            ip = shown?.ip ?: "—",
                            httpPort = shown?.httpPort ?: 0,   // banner is only visible with live info
                            onClick = onNavigateToHotspotSetup
                        )
                    }
                }

                // "Connected but no internet?" → self-test report for the developer.
                AnimatedVisibility(
                    visible = vpnState == VpnState.CONNECTED,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    DevReportHomeButton(modifier = Modifier.padding(top = 4.dp))
                }

                Spacer(modifier = Modifier.height(16.dp + LocalBottomBarPadding.current))
            }
        }
    }

    DevReportDialogHost()
}

@Composable
private fun HotspotBanner(ip: String, httpPort: Int, onClick: () -> Unit) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = "📡", fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics { })
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_hotspot_title),
                    color = AetherCyan,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.home_hotspot_subtitle, ip, httpPort),
                    color = AetherTextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = AetherTextTertiary
            )
        }
    }
}

/**
 * Mode selector: a two-segment [⚡ Auto] [📍 Manual] control + one info row (→ Servers).
 * The segment reflects the STORED mode (DataStore); the info row shows what the tunnel uses.
 */
@Composable
private fun ModeCard(
    autoMode: Boolean?,
    pinnedServer: ServerProfile?,
    activeServer: ServerProfile?,
    vpnState: VpnState,
    switching: Boolean,
    appPathHealth: AppPathHealth,
    autoScanProgress: AutoScanProgress,
    onSelectAuto: () -> Unit,
    onSelectManual: () -> Unit,
    onOpenServers: () -> Unit,
    onRetryAuto: () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            if (autoMode == null) {
                // DataStore not loaded yet: reserve the space, never flash a wrong mode.
                Spacer(modifier = Modifier.fillMaxWidth().height(120.dp))
            } else {
                ModeCardContent(
                    autoMode = autoMode,
                    pinnedServer = pinnedServer,
                    activeServer = activeServer,
                    vpnState = vpnState,
                    switching = switching,
                    appPathHealth = appPathHealth,
                    autoScanProgress = autoScanProgress,
                    onSelectAuto = onSelectAuto,
                    onSelectManual = onSelectManual,
                    onOpenServers = onOpenServers,
                    onRetryAuto = onRetryAuto
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ModeCardContent(
    autoMode: Boolean,
    pinnedServer: ServerProfile?,
    activeServer: ServerProfile?,
    vpnState: VpnState,
    switching: Boolean,
    appPathHealth: AppPathHealth,
    autoScanProgress: AutoScanProgress,
    onSelectAuto: () -> Unit,
    onSelectManual: () -> Unit,
    onOpenServers: () -> Unit,
    onRetryAuto: () -> Unit,
) {
    // ── Segmented control: capsule track + sliding indicator ──
    val indicatorColor = AetherPalette.accentSoft
    val indicatorPos by animateFloatAsState(
        targetValue = if (autoMode) 0f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "modeIndicator"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(AetherSurfaceVariant)
            .padding(4.dp)
            .drawBehind {
                val gap = 4.dp.toPx()
                val w = (size.width - gap) / 2f
                drawRoundRect(
                    color = indicatorColor,
                    topLeft = Offset((w + gap) * indicatorPos, 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(size.height / 2f)
                )
            },
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModeSegment(
            emoji = "⚡",
            label = stringResource(R.string.home_mode_auto),
            selected = autoMode,
            enabled = !switching,
            onClick = onSelectAuto,
            modifier = Modifier.weight(1f)
        )
        ModeSegment(
            emoji = "📍",
            label = stringResource(R.string.home_mode_manual),
            selected = !autoMode,
            enabled = !switching,
            onClick = onSelectManual,
            modifier = Modifier.weight(1f)
        )
    }

    Spacer(modifier = Modifier.height(8.dp))

    // ── Info row (whole row → Servers) ──
    // The service may expose a synthetic "__balancer__" profile before a real pin is known.
    val realActive = activeServer?.takeIf { !it.id.startsWith("__") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                onClickLabel = stringResource(R.string.home_choose_server),
                role = Role.Button,
                onClick = onOpenServers
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when {
            switching -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = AetherCyan,
                    strokeWidth = 2.dp
                )
                InfoText(
                    text = stringResource(R.string.home_switching),
                    modifier = Modifier.weight(1f)
                )
            }
            autoMode -> {
                if (vpnState == VpnState.CONNECTED && realActive != null) {
                    FlagText(realActive.flag)
                    InfoText(
                        text = stringResource(R.string.home_auto_active, realActive.country),
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    InfoText(
                        text = stringResource(R.string.home_auto_hint),
                        secondary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            pinnedServer != null -> {
                FlagText(pinnedServer.flag)
                InfoText(
                    text = if (pinnedServer.latencyMs > 0)
                        stringResource(
                            R.string.home_pinned_latency,
                            pinnedServer.country,
                            pinnedServer.latencyMs
                        )
                    else pinnedServer.country,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.home_change),
                    color = AetherCyan,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            else -> {
                InfoText(
                    text = stringResource(R.string.home_no_server),
                    secondary = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Icon(
            imageVector = Icons.Default.KeyboardArrowRight,
            contentDescription = null,
            tint = AetherTextTertiary
        )
    }

    // ── Manual server down: kill switch holds traffic; offer the way out ──
    if (!autoMode && vpnState == VpnState.BLOCKED && !switching) {
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "⚠",
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clearAndSetSemantics { }
            )
            Text(
                text = stringResource(R.string.home_server_down),
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onSelectAuto,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_switch_to_auto),
                    color = AetherCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    val banner = AutoSearchUi.banner(vpnState, appPathHealth, switching)

    // ── Auto is walking servers: say how far it got (honest progress, not "trying others") ──
    if (banner == AutoSearchUi.Banner.SEARCHING && appPathHealth is AppPathHealth.SEARCHING) {
        val (tried, total) = AutoSearchUi.progress(appPathHealth)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = AetherCyan,
                strokeWidth = 2.dp
            )
            Text(
                text = stringResource(R.string.home_searching_progress, tried, total),
                color = AetherTextSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }

    // Background scan is independent of initial selection; show bounded real counters while it runs.
    if (vpnState == VpnState.CONNECTED && autoScanProgress.running && banner != AutoSearchUi.Banner.SEARCHING) {
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = AetherCyan, strokeWidth = 2.dp)
            Text(
                text = stringResource(R.string.home_background_scan_progress,
                    autoScanProgress.checked, autoScanProgress.total, autoScanProgress.verified),
                color = AetherTextSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // Paused mid-cycle (budget stage done / foreground search / offline / battery): the user
    // sees how far the cycle got and why it stopped, instead of a scan that "hangs" at N/M.
    if (vpnState == VpnState.CONNECTED && !autoScanProgress.running &&
        autoScanProgress.pauseReason != null && autoScanProgress.checked > 0 &&
        banner != AutoSearchUi.Banner.SEARCHING
    ) {
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.home_background_scan_paused,
                    stringResource(
                        when (autoScanProgress.pauseReason) {
                            "budget" -> R.string.home_scan_pause_budget
                            "search" -> R.string.home_scan_pause_search
                            "offline" -> R.string.home_scan_pause_offline
                            "battery" -> R.string.home_scan_pause_battery
                            "network" -> R.string.home_scan_pause_network
                            else -> R.string.home_scan_pause_budget
                        },
                    ),
                    autoScanProgress.checked, autoScanProgress.total,
                    autoScanProgress.verified, autoScanProgress.failed,
                ),
                color = AetherTextSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // ── Auto found nothing on this network: when it retries, retry now, what else can help ──
    if (banner == AutoSearchUi.Banner.EXHAUSTED && appPathHealth is AppPathHealth.EXHAUSTED) {
        val context = androidx.compose.ui.platform.LocalContext.current
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(appPathHealth.nextRetryAtMs) {
            while (true) {
                now = System.currentTimeMillis()
                delay(15_000L)
            }
        }
        val clock = AutoSearchUi.retryClock(
            atMs = appPathHealth.nextRetryAtMs,
            nowMs = now,
            is24h = android.text.format.DateFormat.is24HourFormat(context)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "⚠",
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clearAndSetSemantics { }
            )
            Text(
                text = if (clock != null) stringResource(R.string.home_exhausted_retry_at, clock)
                else stringResource(R.string.home_exhausted_retrying),
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = onRetryAuto,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_retry_now),
                    color = AetherCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Text(
            text = stringResource(R.string.home_exhausted_hint),
            color = AetherTextSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }

    // ── Tunnel up, but the apps' path (DNS / TLS) fails: say so; manual → offer the way out ──
    if (banner == AutoSearchUi.Banner.NO_INTERNET) {
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "⚠",
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clearAndSetSemantics { }
            )
            Text(
                text = stringResource(R.string.home_no_internet_manual),
                color = AetherConnecting,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
        if (!autoMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onOpenServers,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.home_pick_other_server),
                        color = AetherCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(
                    onClick = onSelectAuto,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.home_switch_to_auto),
                        color = AetherCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun FlagText(flag: String) {
    // Decoration only — the country name follows.
    Text(text = flag, fontSize = 24.sp, modifier = Modifier.clearAndSetSemantics { })
}

@Composable
private fun ModeSegment(
    emoji: String,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    val textColor by animateColorAsState(
        targetValue = if (selected) AetherCyan else AetherTextSecondary,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "modeSegmentText"
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Text(
            text = emoji,
            fontSize = 15.sp,
            modifier = Modifier.clearAndSetSemantics { }
        )
        Text(
            text = label,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InfoText(text: String, modifier: Modifier = Modifier, secondary: Boolean = false) {
    Text(
        text = text,
        color = if (secondary) AetherTextSecondary else AetherTextPrimary,
        style = if (secondary) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
        fontWeight = if (secondary) FontWeight.Normal else FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun ActivationStatusCard(
    remainingMillis: Long,
    progress: Float,
    onActivate: () -> Unit,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 700),
        label = "activationProgress",
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Доступ по ключу активен", fontWeight = FontWeight.Bold, color = AetherTextPrimary)
                    Text("Осталось ${formatRemainingTime(remainingMillis)}", color = AetherTextSecondary, fontSize = 13.sp)
                }
                Text("${(progress * 100).toInt()}%", color = AetherCyan, fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                color = AetherCyan,
                trackColor = MaterialTheme.colorScheme.surface,
            )
            TextButton(onClick = onActivate, modifier = Modifier.align(Alignment.End)) {
                Text("Активировать ключ")
            }
        }
    }
}

private fun formatRemainingTime(millis: Long): String {
    val minutesTotal = ((millis.coerceAtLeast(0L) + 59_999L) / 60_000L)
    val days = minutesTotal / (24 * 60)
    val hours = (minutesTotal % (24 * 60)) / 60
    val minutes = minutesTotal % 60
    return when {
        days > 0 -> "${days} дн. ${hours} ч."
        hours > 0 -> "${hours} ч. ${minutes} мин."
        else -> "${minutes.coerceAtLeast(1)} мин."
    }
}
