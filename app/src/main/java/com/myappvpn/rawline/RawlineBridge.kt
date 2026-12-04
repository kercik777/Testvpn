package com.myappvpn.rawline

import android.content.Context
import app.rawline.mobile.SagerNet
import app.rawline.mobile.aidl.ISagerNetService
import app.rawline.mobile.bg.BaseService
import app.rawline.mobile.bg.CoreServiceClient
import app.rawline.mobile.bg.SagerConnection
import app.rawline.mobile.bg.autoselector.AutoSelectorClient
import app.rawline.mobile.bg.autoselector.AutoSelectorStatus
import app.rawline.mobile.bg.test.TestSpec
import app.rawline.mobile.database.DataStore
import app.rawline.mobile.database.GroupRepo
import app.rawline.mobile.database.ProfileManager
import app.rawline.mobile.database.ProxyEntity
import app.rawline.mobile.database.ProxyGroup
import app.rawline.mobile.ui.test.TestSessionClient
import app.rawline.mobile.ui.test.TestUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The shell's single gateway to the Rawline engine. Everything here delegates to
 * Rawline's own mechanisms — SagerConnection/DataStore for service state,
 * ProfileManager/GroupRepo for profiles, TestSessionClient (ICoreService.startTest)
 * for latency tests, CoreServiceClient for subscriptions, AutoSelectorClient for the
 * core auto-selector. No VPN logic is reimplemented in the shell.
 */
object RawlineBridge {

    data class GroupWithProfiles(val group: ProxyGroup, val profiles: List<ProxyEntity>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val mutableState = MutableStateFlow(DataStore.serviceState)
    val serviceState: StateFlow<BaseService.State> = mutableState

    private val mutableProfileName = MutableStateFlow<String?>(null)
    val connectedProfileName: StateFlow<String?> = mutableProfileName

    private val mutableSelectedId = MutableStateFlow(DataStore.selectedProxy)
    val selectedProfileId: StateFlow<Long> = mutableSelectedId

    private val mutableGroups = MutableStateFlow<List<GroupWithProfiles>>(emptyList())
    val groups: StateFlow<List<GroupWithProfiles>> = mutableGroups

    val autoStatus: StateFlow<AutoSelectorStatus> get() = AutoSelectorClient.status
    val testState: StateFlow<TestUiState> get() = TestSessionClient.state

    @Volatile
    private var service: ISagerNetService? = null

    private val connectionCallback = object : SagerConnection.Callback {
        override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
            mutableState.value = state
            if (profileName != null) mutableProfileName.value = profileName
            mutableSelectedId.value = DataStore.selectedProxy
        }

        override fun onServiceConnected(service: ISagerNetService) {
            this@RawlineBridge.service = service
        }

        override fun onServiceDisconnected() {
            service = null
        }

        override fun onBinderDied() {
            service = null
            AutoSelectorClient.reset()
        }
    }

    private val connection = SagerConnection(
        SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, true
    )

    private val profileListener = object : ProfileManager.Listener {
        override suspend fun onAdd(profile: ProxyEntity) = refresh()
        override suspend fun onUpdated(data: List<app.rawline.mobile.aidl.TrafficData>) = refresh()
        override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) = refresh()
        override suspend fun onRemoved(groupId: Long, profileId: Long) = refresh()
    }

    private val groupListener = object : GroupRepo.Listener {
        override suspend fun groupAdd(group: ProxyGroup) = refresh()
        override suspend fun groupUpdated(group: ProxyGroup) = refresh()
        override suspend fun groupRemoved(groupId: Long) = refresh()
        override suspend fun groupUpdated(groupId: Long) = refresh()
    }

    @Volatile
    private var listenersRegistered = false

    /** Bind to the VPN service (activity onStart) and start mirroring engine data. */
    fun connect(context: Context) {
        if (!listenersRegistered) {
            listenersRegistered = true
            ProfileManager.addListener(profileListener)
            GroupRepo.addListener(groupListener)
        }
        connection.connect(context, connectionCallback)
        refresh()
    }

    /** Unbind from the VPN service (activity onStop). Engine listeners stay registered. */
    fun disconnect(context: Context) {
        connection.disconnect(context)
    }

    fun refresh() {
        scope.launch {
            val data = withContext(Dispatchers.IO) {
                GroupRepo.all().map { group ->
                    GroupWithProfiles(group, ProfileManager.members(group.id))
                }
            }
            mutableGroups.value = data
            mutableSelectedId.value = DataStore.selectedProxy
            mutableState.value = DataStore.serviceState
        }
    }

    fun selectProfile(profileId: Long) {
        DataStore.selectedProxy = profileId
        mutableSelectedId.value = profileId
        // Rawline reloads the running service with the newly selected profile.
        if (mutableState.value.started) SagerNet.reloadService()
    }

    fun stop() = SagerNet.stopService()

    fun testGroup(groupId: Long) {
        TestSessionClient.startGroup(TestSpec.KIND_URL, groupId)
    }

    fun testProfiles(profileIds: List<Long>, groupId: Long) {
        TestSessionClient.startProfiles(TestSpec.KIND_URL, profileIds, groupId)
    }

    fun stopTests() = TestSessionClient.stop()

    fun refreshSubscription(groupId: Long) {
        scope.launch {
            runCatching {
                CoreServiceClient.call { it.refreshGroup(groupId, false) }
            }
            refresh()
        }
    }

    fun subscribe(url: String, name: String) {
        scope.launch {
            runCatching {
                CoreServiceClient.call { it.subscribeUrl(url, name, true, false) }
            }
            refresh()
        }
    }

    fun autoRecheck() {
        runCatching { service?.autoSelectorRecheck() }
    }

    fun autoSelectMember(profileId: Long) {
        runCatching { service?.autoSelectorSelect(profileId) }
    }
}
