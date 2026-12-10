package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.PulseCallApp
import com.example.call.ActiveCallUiState
import com.example.call.CallSessionCoordinator
import com.example.data.PulseCallRepository
import com.example.data.local.CallRecordEntity
import com.example.data.local.CallType
import com.example.data.local.FriendEntity
import com.example.data.local.LocalProfileEntity
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.data.local.VideoQualityPreset
import com.example.p2p.DiscoveredPeer
import com.example.p2p.IncomingFriendRequest
import com.example.p2p.InviteCodeCodec
import com.example.p2p.InviteKind
import com.example.p2p.LocalNetworkSignaling
import com.example.p2p.ServerlessInvitePayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InviteSessionUiState(
    val isGenerating: Boolean = false,
    val generatedOfferCode: String? = null,
    val generatedAnswerCode: String? = null,
    val pendingScannedOffer: ServerlessInvitePayload? = null,
    val statusNote: String? = null,
    val errorNote: String? = null
)

class PulseCallViewModel(
    private val repository: PulseCallRepository,
    private val localSignaling: LocalNetworkSignaling,
    val callCoordinator: CallSessionCoordinator
) : ViewModel() {

    val profile: StateFlow<LocalProfileEntity?> = repository.profileFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val friends: StateFlow<List<FriendEntity>> = repository.friendsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val callHistory: StateFlow<List<CallRecordEntity>> = repository.callHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val settings: StateFlow<UserSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val discoveredPeers: StateFlow<Map<String, DiscoveredPeer>> = localSignaling.discoveredPeers
    val isLocalDiscoveryActive: StateFlow<Boolean> = localSignaling.isLocalActive
    val incomingFriendRequests: StateFlow<List<IncomingFriendRequest>> = localSignaling.incomingFriendRequests
    val activeCall: StateFlow<ActiveCallUiState> = callCoordinator.callState

    private val _inviteUiState = MutableStateFlow(InviteSessionUiState())
    val inviteUiState: StateFlow<InviteSessionUiState> = _inviteUiState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    init {
        viewModelScope.launch {
            localSignaling.toastEvents.collect { msg -> _snackbarMessages.tryEmit(msg) }
        }
        viewModelScope.launch {
            callCoordinator.events.collect { msg -> _snackbarMessages.tryEmit(msg) }
        }
        viewModelScope.launch {
            profile.collect { prof ->
                if (prof != null) {
                    localSignaling.startIfReady()
                }
            }
        }
    }

    fun isValidUsername(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length in 3..24 && trimmed.matches(Regex("^[a-zA-Z0-9_]+$"))
    }

    fun saveUsername(username: String, onSaved: () -> Unit) {
        if (!isValidUsername(username)) return
        viewModelScope.launch {
            repository.createOrUpdateProfile(username.trim())
            localSignaling.refreshAdvertising()
            onSaved()
        }
    }

    fun sendFriendRequest(peer: DiscoveredPeer) {
        localSignaling.sendFriendRequest(peer)
    }

    fun acceptFriendRequest(request: IncomingFriendRequest) {
        localSignaling.acceptFriendRequest(request)
    }

    fun rejectFriendRequest(request: IncomingFriendRequest) {
        localSignaling.rejectFriendRequest(request)
    }

    fun removeFriend(friendDeviceId: String) {
        viewModelScope.launch {
            repository.removeFriend(friendDeviceId)
            _snackbarMessages.tryEmit("Friend removed from this device")
        }
    }

    fun startDirectCall(friend: FriendEntity, callType: CallType) {
        callCoordinator.startDirectFriendCall(friend, callType)
    }

    fun triggerRecoveryScan() {
        localSignaling.triggerRecoveryScan()
    }

    // --- Serverless QR / Invite Code Handshake ---

    fun generateServerlessOffer(callType: CallType) {
        viewModelScope.launch {
            _inviteUiState.value = InviteSessionUiState(
                isGenerating = true,
                statusNote = "Gathering direct ICE routes & signing E2EE keys…"
            )
            val code = callCoordinator.createServerlessInviteOffer(callType)
            if (code != null) {
                _inviteUiState.value = InviteSessionUiState(
                    isGenerating = false,
                    generatedOfferCode = code,
                    statusNote = "Share this QR or Invite Code with your friend, then scan or paste their Reply Code."
                )
            } else {
                _inviteUiState.value = InviteSessionUiState(
                    isGenerating = false,
                    errorNote = "Could not create WebRTC offer. Check camera/microphone permissions."
                )
            }
        }
    }

    fun processScannedOrPastedCode(rawCode: String) {
        val decoded = InviteCodeCodec.decodeAndVerifyInvite(rawCode)
        if (decoded == null) {
            _inviteUiState.value = _inviteUiState.value.copy(
                errorNote = "Invalid or tampered OurCall code (ECDSA signature check failed)."
            )
            return
        }

        when (decoded.kind) {
            InviteKind.OFFER -> {
                _inviteUiState.value = _inviteUiState.value.copy(
                    pendingScannedOffer = decoded,
                    errorNote = null,
                    statusNote = "Verified signed ${decoded.callType.name.lowercase()} invite from ${decoded.username}."
                )
            }
            InviteKind.ANSWER -> {
                viewModelScope.launch {
                    val ok = callCoordinator.applyServerlessReplyAnswer(decoded)
                    if (ok) {
                        _inviteUiState.value = InviteSessionUiState(
                            statusNote = "Verified ${decoded.username}'s reply! Opening direct E2EE tunnel…"
                        )
                    } else {
                        _inviteUiState.value = _inviteUiState.value.copy(
                            errorNote = "Reply code does not match your active offer session or failed DTLS check."
                        )
                    }
                }
            }
        }
    }

    fun acceptPendingInviteOffer() {
        val offer = _inviteUiState.value.pendingScannedOffer ?: return
        viewModelScope.launch {
            _inviteUiState.value = _inviteUiState.value.copy(
                isGenerating = true,
                errorNote = null,
                statusNote = "Creating signed E2EE Reply Code…"
            )
            val replyCode = callCoordinator.acceptServerlessInviteOffer(offer)
            if (replyCode != null) {
                _inviteUiState.value = InviteSessionUiState(
                    isGenerating = false,
                    generatedAnswerCode = replyCode,
                    statusNote = "Have ${offer.username} scan or paste this Reply Code to start the encrypted call!"
                )
            } else {
                _inviteUiState.value = _inviteUiState.value.copy(
                    isGenerating = false,
                    errorNote = "Unable to generate reply code. Please try again."
                )
            }
        }
    }

    fun dismissPendingInviteOffer() {
        _inviteUiState.value = _inviteUiState.value.copy(pendingScannedOffer = null)
    }

    fun resetInviteSession() {
        if (callCoordinator.callState.value.isServerlessQrSession &&
            callCoordinator.callState.value.phase != com.example.call.CallPhase.CONNECTED
        ) {
            callCoordinator.endActiveCall()
        }
        _inviteUiState.value = InviteSessionUiState()
    }

    // --- Settings ---

    fun setPublicDiscoverable(enabled: Boolean) {
        viewModelScope.launch {
            repository.setPublicDiscoverable(enabled)
            localSignaling.refreshAdvertising()
        }
    }

    fun setSecureScreenEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setSecureScreenEnabled(enabled) }
    }

    fun setNoiseSuppressionEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setNoiseSuppressionEnabled(enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setVideoQualityPreset(preset: VideoQualityPreset) {
        viewModelScope.launch { repository.setVideoQualityPreset(preset) }
    }

    companion object {
        fun factory(app: PulseCallApp): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return PulseCallViewModel(
                    repository = app.repository,
                    localSignaling = app.localSignaling,
                    callCoordinator = app.callCoordinator
                ) as T
            }
        }
    }
}
