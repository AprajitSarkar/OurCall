package com.example.call

import android.content.Context
import com.example.crypto.CryptoManager
import com.example.data.PulseCallRepository
import com.example.data.local.CallDirection
import com.example.data.local.CallStatus
import com.example.data.local.CallType
import com.example.data.local.FriendEntity
import com.example.p2p.IncomingLanCallOffer
import com.example.p2p.InviteCodeCodec
import com.example.p2p.InviteKind
import com.example.p2p.LocalNetworkSignaling
import com.example.p2p.ServerlessInvitePayload
import com.example.webrtc.VideoTelemetry
import com.example.webrtc.WebRtcCallEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.VideoSink
import java.util.UUID

enum class CallPhase {
    IDLE,
    OUTGOING_RINGING,
    INCOMING_RINGING,
    CONNECTING,
    CONNECTED,
    ENDED
}

data class ActiveCallUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val callId: String = "",
    val callType: CallType = CallType.VIDEO,
    val direction: CallDirection = CallDirection.OUTGOING,
    val peerDeviceId: String = "",
    val peerUsername: String = "",
    val peerPublicKeyBase64: String = "",
    val safetyCode: String = "",
    val isMuted: Boolean = false,
    val isVideoEnabled: Boolean = true,
    val isFrontCamera: Boolean = true,
    val hasRemoteVideo: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val connectedAtMillis: Long? = null,
    val telemetry: VideoTelemetry = VideoTelemetry(),
    val audioRoute: AudioRouteState = AudioRouteState(),
    val isServerlessQrSession: Boolean = false,
    val generatedOfferCode: String? = null,
    val generatedAnswerCode: String? = null,
    val errorMessage: String? = null
)

/**
 * Coordinates WebRTC media, local LAN signaling, serverless QR/Invite handshakes,
 * multi-device audio routing, ongoing call notifications, and encrypted DataChannel
 * peer-to-peer call history & recovery sync.
 */
class CallSessionCoordinator(
    private val context: Context,
    private val repository: PulseCallRepository,
    private val localSignaling: LocalNetworkSignaling
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val webRtcEngine = WebRtcCallEngine(context)
    val audioRouteManager = AudioRouteManager(context)

    private val _callState = MutableStateFlow(ActiveCallUiState())
    val callState: StateFlow<ActiveCallUiState> = _callState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var pendingIncomingOffer: IncomingLanCallOffer? = null
    private var activeRemoteHost: String? = null
    private var activeRemotePort: Int = 0
    private var callStartedAtMillis: Long = 0L
    private var timerJob: Job? = null
    private var hasSyncedRecoveryOverDc = false

    val eglBase: EglBase
        get() = webRtcEngine.eglBase

    init {
        observeSignalingAndEngine()
    }

    private fun observeSignalingAndEngine() {
        // Incoming LAN call offers from verified friends
        scope.launch {
            localSignaling.incomingCallOffers.collect { offer ->
                if (_callState.value.phase != CallPhase.IDLE) {
                    localSignaling.sendCallEnd(offer.callerHost, offer.callerPort, offer.callId, rejected = true)
                    return@collect
                }
                pendingIncomingOffer = offer
                activeRemoteHost = offer.callerHost
                activeRemotePort = offer.callerPort
                callStartedAtMillis = System.currentTimeMillis()

                val myProfile = repository.getProfileOnce()
                val safety = if (myProfile != null) {
                    CryptoManager.computeSafetyCode(
                        myProfile.publicKeyBase64,
                        offer.callerPublicKeyBase64,
                        dtlsFingerprintA = "",
                        dtlsFingerprintB = offer.dtlsFingerprint
                    )
                } else ""

                _callState.value = ActiveCallUiState(
                    phase = CallPhase.INCOMING_RINGING,
                    callId = offer.callId,
                    callType = offer.callType,
                    direction = CallDirection.INCOMING,
                    peerDeviceId = offer.callerDeviceId,
                    peerUsername = offer.callerUsername,
                    peerPublicKeyBase64 = offer.callerPublicKeyBase64,
                    safetyCode = safety,
                    isVideoEnabled = offer.callType == CallType.VIDEO,
                    audioRoute = audioRouteManager.state.value
                )
                CallNotificationManager.showIncomingNotification(context, offer.callerUsername, offer.callType)
            }
        }

        // Remote LAN call answer
        scope.launch {
            localSignaling.remoteCallAnswers.collect { (callId, answerSdp) ->
                val cur = _callState.value
                if (cur.callId == callId && (cur.phase == CallPhase.OUTGOING_RINGING || cur.phase == CallPhase.CONNECTING)) {
                    _callState.update { it.copy(phase = CallPhase.CONNECTING) }
                    val ok = webRtcEngine.setRemoteAnswer(answerSdp)
                    if (ok) {
                        recomputeSafetyCodeWithDtls()
                    } else {
                        _events.tryEmit("Security alert: DTLS fingerprint mismatch. Call aborted.")
                        endActiveCall()
                    }
                }
            }
        }

        // Trickle ICE candidates over LAN
        scope.launch {
            localSignaling.remoteIceCandidates.collect { (callAndMid, candidate, mLineIndex) ->
                val parts = callAndMid.split("|", limit = 2)
                if (parts.size == 2 && parts[0] == _callState.value.callId) {
                    webRtcEngine.addRemoteIceCandidate(parts[1], mLineIndex, candidate)
                }
            }
        }

        // Remote hangup / decline
        scope.launch {
            localSignaling.remoteCallEnded.collect { (callId, reason) ->
                if (_callState.value.callId == callId && _callState.value.phase != CallPhase.IDLE) {
                    val wasDeclined = reason == "REJECTED"
                    if (wasDeclined) {
                        _events.tryEmit("${_callState.value.peerUsername} declined the call")
                    }
                    finalizeCall(
                        status = if (wasDeclined) CallStatus.DECLINED else if (_callState.value.phase == CallPhase.CONNECTED) CallStatus.COMPLETED else CallStatus.MISSED,
                        notifyRemote = false
                    )
                }
            }
        }

        // Local ICE candidates -> send over LAN when in a LAN call
        scope.launch {
            webRtcEngine.localIceCandidates.collect { candidate ->
                val host = activeRemoteHost
                val port = activeRemotePort
                val cur = _callState.value
                if (!cur.isServerlessQrSession && !host.isNullOrBlank() && port > 0 && cur.callId.isNotBlank()) {
                    localSignaling.sendIceCandidate(
                        host = host,
                        port = port,
                        callId = cur.callId,
                        sdpMid = candidate.sdpMid ?: "0",
                        sdpMLineIndex = candidate.sdpMLineIndex,
                        candidateSdp = candidate.sdp
                    )
                }
            }
        }

        // WebRTC connection state transitions
        scope.launch {
            webRtcEngine.connectionState.collect { pcState ->
                val cur = _callState.value
                if (cur.phase == CallPhase.IDLE) return@collect
                when (pcState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        if (cur.phase != CallPhase.CONNECTED) {
                            val now = System.currentTimeMillis()
                            _callState.update {
                                it.copy(
                                    phase = CallPhase.CONNECTED,
                                    connectedAtMillis = now
                                )
                            }
                            recomputeSafetyCodeWithDtls()
                            startTimer()
                            syncOngoingNotification()
                        }
                    }
                    PeerConnection.PeerConnectionState.FAILED,
                    PeerConnection.PeerConnectionState.DISCONNECTED -> {
                        if (cur.phase == CallPhase.CONNECTED) {
                            _events.tryEmit("Peer connection ended")
                            finalizeCall(CallStatus.COMPLETED, notifyRemote = false)
                        }
                    }
                    else -> {}
                }
            }
        }

        // Mirror engine video state & telemetry
        scope.launch {
            webRtcEngine.hasRemoteVideo.collect { hasVideo ->
                _callState.update { it.copy(hasRemoteVideo = hasVideo) }
            }
        }
        scope.launch {
            webRtcEngine.isFrontCamera.collect { isFront ->
                _callState.update { it.copy(isFrontCamera = isFront) }
            }
        }
        scope.launch {
            webRtcEngine.videoTelemetry.collect { telemetry ->
                _callState.update { it.copy(telemetry = telemetry) }
            }
        }

        // Mirror audio route updates into Call UI + Ongoing Notification
        scope.launch {
            audioRouteManager.state.collect { route ->
                _callState.update { it.copy(audioRoute = route) }
                if (_callState.value.phase == CallPhase.CONNECTED || _callState.value.phase == CallPhase.OUTGOING_RINGING) {
                    syncOngoingNotification()
                }
            }
        }

        // Encrypted WebRTC DataChannel open -> run automatic P2P recovery / sync!
        scope.launch {
            webRtcEngine.isDataChannelOpen.collect { open ->
                if (open && !hasSyncedRecoveryOverDc) {
                    hasSyncedRecoveryOverDc = true
                    sendEncryptedDataChannelProbe()
                }
            }
        }

        // Incoming encrypted WebRTC DataChannel messages (AES-256-GCM inside DTLS!)
        scope.launch {
            webRtcEngine.dataChannelMessages.collect { rawCipher ->
                handleEncryptedDataChannelMessage(rawCipher)
            }
        }
    }

    /**
     * Places a direct 1-tap encrypted call to an online friend on the local Wi-Fi/hotspot.
     */
    fun startDirectFriendCall(friend: FriendEntity, callType: CallType) {
        scope.launch {
            val discovered = localSignaling.discoveredPeers.value[friend.friendDeviceId]
            val targetHost = discovered?.hostAddress ?: friend.lastHostAddress
            val targetPort = discovered?.port ?: friend.lastPort
            if (targetHost.isNullOrBlank() || targetPort <= 0) {
                _events.tryEmit("${friend.username} isn't on local Wi-Fi. Use QR / Invite Code to call anywhere!")
                return@launch
            }

            val myProfile = repository.getProfileOnce() ?: return@launch
            val settings = repository.settingsFlow.first()
            val callId = UUID.randomUUID().toString()
            activeRemoteHost = targetHost
            activeRemotePort = targetPort
            callStartedAtMillis = System.currentTimeMillis()
            hasSyncedRecoveryOverDc = false

            audioRouteManager.startForCall(defaultToSpeaker = callType == CallType.VIDEO)

            val baseSafety = CryptoManager.computeSafetyCode(myProfile.publicKeyBase64, friend.publicKeyBase64)
            _callState.value = ActiveCallUiState(
                phase = CallPhase.OUTGOING_RINGING,
                callId = callId,
                callType = callType,
                direction = CallDirection.OUTGOING,
                peerDeviceId = friend.friendDeviceId,
                peerUsername = friend.username,
                peerPublicKeyBase64 = friend.publicKeyBase64,
                safetyCode = baseSafety,
                isVideoEnabled = callType == CallType.VIDEO,
                audioRoute = audioRouteManager.state.value
            )

            webRtcEngine.startSession(
                isVideoCall = callType == CallType.VIDEO,
                videoPreset = settings.videoQualityPreset,
                noiseSuppression = settings.noiseSuppressionEnabled,
                isInitiator = true
            )

            val offerSdp = webRtcEngine.createOffer(waitForFullIce = false, isVideoCall = callType == CallType.VIDEO)
            if (offerSdp == null) {
                _events.tryEmit("Unable to initialize encrypted WebRTC session")
                finalizeCall(CallStatus.MISSED, notifyRemote = false)
                return@launch
            }

            localSignaling.sendCallOffer(
                host = targetHost,
                port = targetPort,
                callId = callId,
                callType = callType,
                offerSdp = offerSdp
            )
            syncOngoingNotification()
        }
    }

    /**
     * Accepts an incoming LAN call offer (from in-app popup or Android CallStyle notification).
     */
    fun acceptIncomingLanCall() {
        val offer = pendingIncomingOffer ?: return
        pendingIncomingOffer = null
        CallNotificationManager.cancelIncomingNotification(context)

        scope.launch {
            val settings = repository.settingsFlow.first()
            hasSyncedRecoveryOverDc = false
            audioRouteManager.startForCall(defaultToSpeaker = offer.callType == CallType.VIDEO)

            _callState.update { it.copy(phase = CallPhase.CONNECTING) }
            webRtcEngine.startSession(
                isVideoCall = offer.callType == CallType.VIDEO,
                videoPreset = settings.videoQualityPreset,
                noiseSuppression = settings.noiseSuppressionEnabled,
                isInitiator = false,
                pinnedPeerDtlsFingerprint = offer.dtlsFingerprint
            )
            val answerSdp = webRtcEngine.acceptOfferAndCreateAnswer(
                remoteOfferSdp = offer.offerSdp,
                waitForFullIce = false,
                isVideoCall = offer.callType == CallType.VIDEO
            )
            if (answerSdp == null) {
                _events.tryEmit("Call handshake verification failed")
                finalizeCall(CallStatus.DECLINED, notifyRemote = true)
                return@launch
            }
            recomputeSafetyCodeWithDtls()
            localSignaling.sendCallAnswer(offer.callerHost, offer.callerPort, offer.callId, answerSdp)
            syncOngoingNotification()
        }
    }

    fun declineIncomingCall() {
        val offer = pendingIncomingOffer
        pendingIncomingOffer = null
        CallNotificationManager.cancelIncomingNotification(context)
        if (offer != null) {
            localSignaling.sendCallEnd(offer.callerHost, offer.callerPort, offer.callId, rejected = true)
        }
        finalizeCall(CallStatus.DECLINED, notifyRemote = false)
    }

    // =========================================================================
    // 100% SERVERLESS CROSS-NETWORK QR / INVITE CODE HANDSHAKE
    // =========================================================================

    /**
     * Step 1 (Initiator): Starts a WebRTC session, gathers full STUN/host ICE candidates,
     * and produces a cryptographically signed Invite Code ("PC1:...") & QR payload.
     */
    suspend fun createServerlessInviteOffer(callType: CallType): String? {
        val profile = repository.getProfileOnce() ?: return null
        val settings = repository.settingsFlow.first()
        val callId = UUID.randomUUID().toString()
        callStartedAtMillis = System.currentTimeMillis()
        hasSyncedRecoveryOverDc = false
        activeRemoteHost = null
        activeRemotePort = 0

        audioRouteManager.startForCall(defaultToSpeaker = callType == CallType.VIDEO)
        webRtcEngine.startSession(
            isVideoCall = callType == CallType.VIDEO,
            videoPreset = settings.videoQualityPreset,
            noiseSuppression = settings.noiseSuppressionEnabled,
            isInitiator = true
        )
        val fullOfferSdp = webRtcEngine.createOffer(waitForFullIce = true, isVideoCall = callType == CallType.VIDEO)
            ?: return null

        val signedCode = InviteCodeCodec.encodeSignedInvite(
            kind = InviteKind.OFFER,
            callId = callId,
            callType = callType,
            deviceId = profile.deviceId,
            username = profile.username,
            publicKeyBase64 = profile.publicKeyBase64,
            privateKeyBase64 = profile.privateKeyBase64,
            sdp = fullOfferSdp
        )

        _callState.value = ActiveCallUiState(
            phase = CallPhase.OUTGOING_RINGING,
            callId = callId,
            callType = callType,
            direction = CallDirection.OUTGOING,
            peerUsername = "Awaiting Reply Code…",
            isVideoEnabled = callType == CallType.VIDEO,
            audioRoute = audioRouteManager.state.value,
            isServerlessQrSession = true,
            generatedOfferCode = signedCode
        )
        return signedCode
    }

    /**
     * Step 2 (Responder): Accepts a verified Offer invite payload, saves the peer as a friend
     * with their pinned public key, and returns the signed Reply Code ("PC1:...") to show/send back.
     */
    suspend fun acceptServerlessInviteOffer(offer: ServerlessInvitePayload): String? {
        val profile = repository.getProfileOnce() ?: return null
        val settings = repository.settingsFlow.first()
        callStartedAtMillis = System.currentTimeMillis()
        hasSyncedRecoveryOverDc = false
        activeRemoteHost = null
        activeRemotePort = 0

        // Persist accepted friend with pinned EC P-256 identity key
        val friend = repository.upsertFriend(
            friendDeviceId = offer.deviceId,
            username = offer.username,
            peerPublicKeyBase64 = offer.publicKeyBase64
        )

        audioRouteManager.startForCall(defaultToSpeaker = offer.callType == CallType.VIDEO)
        webRtcEngine.startSession(
            isVideoCall = offer.callType == CallType.VIDEO,
            videoPreset = settings.videoQualityPreset,
            noiseSuppression = settings.noiseSuppressionEnabled,
            isInitiator = false,
            pinnedPeerDtlsFingerprint = offer.dtlsFingerprint
        )

        val fullAnswerSdp = webRtcEngine.acceptOfferAndCreateAnswer(
            remoteOfferSdp = offer.sdp,
            waitForFullIce = true,
            isVideoCall = offer.callType == CallType.VIDEO
        ) ?: return null

        val replyCode = InviteCodeCodec.encodeSignedInvite(
            kind = InviteKind.ANSWER,
            callId = offer.callId,
            callType = offer.callType,
            deviceId = profile.deviceId,
            username = profile.username,
            publicKeyBase64 = profile.publicKeyBase64,
            privateKeyBase64 = profile.privateKeyBase64,
            sdp = fullAnswerSdp
        )

        val safety = CryptoManager.computeSafetyCode(
            profile.publicKeyBase64,
            offer.publicKeyBase64,
            webRtcEngine.localDtlsFingerprint,
            webRtcEngine.remoteDtlsFingerprint
        )

        _callState.value = ActiveCallUiState(
            phase = CallPhase.CONNECTING,
            callId = offer.callId,
            callType = offer.callType,
            direction = CallDirection.INCOMING,
            peerDeviceId = friend.friendDeviceId,
            peerUsername = friend.username,
            peerPublicKeyBase64 = friend.publicKeyBase64,
            safetyCode = safety,
            isVideoEnabled = offer.callType == CallType.VIDEO,
            audioRoute = audioRouteManager.state.value,
            isServerlessQrSession = true,
            generatedAnswerCode = replyCode
        )
        syncOngoingNotification()
        return replyCode
    }

    /**
     * Step 3 (Initiator): Applies the verified Reply Code from the responder, pinning their
     * public key + DTLS fingerprint and snapping open the direct encrypted WebRTC tunnel!
     */
    suspend fun applyServerlessReplyAnswer(answer: ServerlessInvitePayload): Boolean {
        val profile = repository.getProfileOnce() ?: return false
        val cur = _callState.value
        if (cur.callId.isBlank() || answer.callId != cur.callId) return false

        val ok = webRtcEngine.setRemoteAnswer(answer.sdp, expectedDtlsFp = answer.dtlsFingerprint)
        if (!ok) return false

        val friend = repository.upsertFriend(
            friendDeviceId = answer.deviceId,
            username = answer.username,
            peerPublicKeyBase64 = answer.publicKeyBase64
        )
        val safety = CryptoManager.computeSafetyCode(
            profile.publicKeyBase64,
            answer.publicKeyBase64,
            webRtcEngine.localDtlsFingerprint,
            webRtcEngine.remoteDtlsFingerprint
        )

        _callState.update {
            it.copy(
                phase = CallPhase.CONNECTING,
                peerDeviceId = friend.friendDeviceId,
                peerUsername = friend.username,
                peerPublicKeyBase64 = friend.publicKeyBase64,
                safetyCode = safety
            )
        }
        syncOngoingNotification()
        return true
    }

    // =========================================================================
    // LIVE CALL CONTROLS (SYNCED BETWEEN UI & NOTIFICATION)
    // =========================================================================

    fun toggleMute() {
        val nextMuted = !_callState.value.isMuted
        webRtcEngine.setAudioMuted(nextMuted)
        _callState.update { it.copy(isMuted = nextMuted) }
        syncOngoingNotification()
    }

    fun toggleSpeaker() {
        audioRouteManager.toggleSpeaker()
        _callState.update { it.copy(audioRoute = audioRouteManager.state.value) }
        syncOngoingNotification()
    }

    fun selectAudioEndpoint(endpointId: Int) {
        audioRouteManager.selectEndpoint(endpointId)
        _callState.update { it.copy(audioRoute = audioRouteManager.state.value) }
        syncOngoingNotification()
    }

    fun toggleVideo() {
        val nextEnabled = !_callState.value.isVideoEnabled
        webRtcEngine.setVideoEnabled(nextEnabled)
        _callState.update { it.copy(isVideoEnabled = nextEnabled) }
    }

    fun switchCamera() {
        webRtcEngine.switchCamera()
    }

    fun attachLocalVideoSink(sink: VideoSink?) = webRtcEngine.attachLocalSink(sink)
    fun attachRemoteVideoSink(sink: VideoSink?) = webRtcEngine.attachRemoteSink(sink)

    fun endActiveCall() {
        val cur = _callState.value
        val status = if (cur.phase == CallPhase.CONNECTED) CallStatus.COMPLETED else CallStatus.MISSED
        finalizeCall(status = status, notifyRemote = true)
    }

    private fun finalizeCall(status: CallStatus, notifyRemote: Boolean) {
        val cur = _callState.value
        timerJob?.cancel()
        timerJob = null
        pendingIncomingOffer = null

        CallNotificationManager.cancelIncomingNotification(context)
        CallForegroundService.stop(context)

        if (notifyRemote && !cur.isServerlessQrSession) {
            val host = activeRemoteHost
            val port = activeRemotePort
            if (!host.isNullOrBlank() && port > 0 && cur.callId.isNotBlank()) {
                localSignaling.sendCallEnd(host, port, cur.callId, rejected = status == CallStatus.DECLINED)
            }
        }

        // Save call record locally on device (if we had an identified peer)
        if (cur.callId.isNotBlank() && cur.peerDeviceId.isNotBlank() && cur.peerUsername.isNotBlank()) {
            val duration = cur.elapsedSeconds
            val started = if (callStartedAtMillis > 0L) callStartedAtMillis else System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                repository.recordCall(
                    callId = cur.callId,
                    friendDeviceId = cur.peerDeviceId,
                    friendUsername = cur.peerUsername,
                    callType = cur.callType,
                    direction = cur.direction,
                    status = status,
                    startedAt = started,
                    durationSeconds = duration
                )
            }
        }

        webRtcEngine.releaseSession()
        audioRouteManager.stopAfterCall()
        activeRemoteHost = null
        activeRemotePort = 0
        hasSyncedRecoveryOverDc = false
        _callState.value = ActiveCallUiState(phase = CallPhase.IDLE)
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (_callState.value.phase == CallPhase.CONNECTED) {
                delay(1000L)
                _callState.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1L) }
            }
        }
    }

    private fun recomputeSafetyCodeWithDtls() {
        scope.launch {
            val myProfile = repository.getProfileOnce() ?: return@launch
            val cur = _callState.value
            if (cur.peerPublicKeyBase64.isBlank()) return@launch
            val safety = CryptoManager.computeSafetyCode(
                publicKeyA = myProfile.publicKeyBase64,
                publicKeyB = cur.peerPublicKeyBase64,
                dtlsFingerprintA = webRtcEngine.localDtlsFingerprint,
                dtlsFingerprintB = webRtcEngine.remoteDtlsFingerprint
            )
            _callState.update { it.copy(safetyCode = safety) }
        }
    }

    private fun syncOngoingNotification() {
        val cur = _callState.value
        if (cur.phase == CallPhase.IDLE || cur.phase == CallPhase.INCOMING_RINGING || cur.peerUsername.isBlank()) {
            return
        }
        val statusLabel = when (cur.phase) {
            CallPhase.OUTGOING_RINGING -> "Ringing…"
            CallPhase.CONNECTING -> "Securing E2EE link…"
            CallPhase.CONNECTED -> if (cur.callType == CallType.VIDEO) "Encrypted Video Call" else "Encrypted Voice Call"
            else -> "OurCall"
        }
        CallForegroundService.startOrUpdate(
            context = context,
            peerUsername = cur.peerUsername,
            callType = cur.callType,
            statusLabel = statusLabel,
            isMuted = cur.isMuted,
            isSpeakerOn = cur.audioRoute.isSpeakerOn,
            connectedAtMillis = cur.connectedAtMillis
        )
    }

    // =========================================================================
    // DOUBLE-ENCRYPTED (AES-256-GCM) WEBRTC DATACHANNEL SYNC & RECOVERY
    // =========================================================================

    private fun sendEncryptedDataChannelProbe() {
        scope.launch(Dispatchers.IO) {
            val myProfile = repository.getProfileOnce() ?: return@launch
            val peerPub = _callState.value.peerPublicKeyBase64
            if (peerPub.isBlank()) return@launch
            val msg = JSONObject().apply {
                put("kind", "RECOVERY_PROBE")
                put("deviceId", myProfile.deviceId)
                put("username", myProfile.username)
                put("publicKey", myProfile.publicKeyBase64)
            }.toString()
            val encrypted = CryptoManager.encryptForPeer(myProfile.privateKeyBase64, peerPub, msg)
            webRtcEngine.sendDataChannelText(encrypted)
        }
    }

    private fun handleEncryptedDataChannelMessage(ciphertext: String) {
        scope.launch(Dispatchers.IO) {
            val myProfile = repository.getProfileOnce() ?: return@launch
            val peerPub = _callState.value.peerPublicKeyBase64
            if (peerPub.isBlank()) return@launch
            val plaintext = CryptoManager.decryptFromPeer(myProfile.privateKeyBase64, peerPub, ciphertext)
                ?: return@launch
            val obj = try {
                JSONObject(plaintext)
            } catch (_: Exception) {
                return@launch
            }
            when (obj.optString("kind")) {
                "RECOVERY_PROBE" -> {
                    val bundle = repository.buildRecoveryBundleIfMatched(
                        probeDeviceId = obj.getString("deviceId"),
                        probeUsername = obj.getString("username"),
                        probeNewPublicKey = obj.getString("publicKey")
                    ) ?: return@launch
                    val reply = JSONObject().apply {
                        put("kind", "RECOVERY_BUNDLE")
                        put("bundle", bundle)
                    }.toString()
                    val encReply = CryptoManager.encryptForPeer(myProfile.privateKeyBase64, peerPub, reply)
                    webRtcEngine.sendDataChannelText(encReply)
                }
                "RECOVERY_BUNDLE" -> {
                    val bundleStr = obj.optString("bundle", "")
                    if (bundleStr.isNotBlank()) {
                        val restored = repository.ingestRecoveryBundle(bundleStr)
                        if (restored != null && restored.second > 0) {
                            _events.tryEmit("Synced ${restored.second} call record(s) directly from ${restored.first}")
                        }
                    }
                }
            }
        }
    }
}
