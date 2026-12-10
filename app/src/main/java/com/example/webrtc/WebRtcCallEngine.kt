package com.example.webrtc

import android.content.Context
import android.util.Log
import com.example.crypto.CryptoManager
import com.example.data.local.VideoQualityPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer

data class VideoTelemetry(
    val captureLabel: String = "HD • Auto",
    val actualResolution: String = "",
    val actualFps: Int = 0,
    val connectionQuality: String = "Direct P2P"
)

/**
 * Pure peer-to-peer WebRTC engine enforcing DTLS-SRTP media encryption,
 * maximum hardware camera capture (60/120fps adaptive), and an encrypted
 * WebRTC DataChannel for peer-to-peer sync & reinstall recovery.
 */
class WebRtcCallEngine(private val context: Context) {

    companion object {
        private const val TAG = "WebRtcCallEngine"
        private const val DATA_CHANNEL_LABEL = "pulsecall-e2ee-sync"
        private val STUN_SERVERS = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer()
        )
    }

    val eglBase: EglBase = EglBase.create()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null

    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSender: RtpSender? = null

    private var localSink: VideoSink? = null
    private var remoteSink: VideoSink? = null
    private var remoteVideoTrack: VideoTrack? = null

    private var currentIsFrontCamera = true
    private var iceGatheringDeferred: CompletableDeferred<Unit>? = null
    private var statsPollingActive = false

    private val _connectionState = MutableStateFlow(PeerConnection.PeerConnectionState.NEW)
    val connectionState: StateFlow<PeerConnection.PeerConnectionState> = _connectionState.asStateFlow()

    private val _hasRemoteVideo = MutableStateFlow(false)
    val hasRemoteVideo: StateFlow<Boolean> = _hasRemoteVideo.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _videoTelemetry = MutableStateFlow(VideoTelemetry())
    val videoTelemetry: StateFlow<VideoTelemetry> = _videoTelemetry.asStateFlow()

    private val _localIceCandidates = MutableSharedFlow<IceCandidate>(extraBufferCapacity = 64)
    val localIceCandidates: SharedFlow<IceCandidate> = _localIceCandidates.asSharedFlow()

    private val _dataChannelMessages = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val dataChannelMessages: SharedFlow<String> = _dataChannelMessages.asSharedFlow()

    private val _isDataChannelOpen = MutableStateFlow(false)
    val isDataChannelOpen: StateFlow<Boolean> = _isDataChannelOpen.asStateFlow()

    private var expectedPeerDtlsFingerprint: String? = null
    var localDtlsFingerprint: String = ""
        private set
    var remoteDtlsFingerprint: String = ""
        private set

    private fun ensureFactory(noiseSuppression: Boolean) {
        if (factory != null) return
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)

        val audioModule = JavaAudioDeviceModule.builder(context.applicationContext)
            .setUseHardwareAcousticEchoCanceler(noiseSuppression)
            .setUseHardwareNoiseSuppressor(noiseSuppression)
            .createAudioDeviceModule()

        val encoderFactory = DefaultVideoEncoderFactory(
            eglBase.eglBaseContext,
            /* enableIntelVp8Encoder = */ true,
            /* enableH264HighProfile = */ true
        )
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()

        audioModule.release()
    }

    /**
     * Prepares a fresh 1-to-1 encrypted PeerConnection with audio and optional max-FPS video.
     */
    fun startSession(
        isVideoCall: Boolean,
        videoPreset: VideoQualityPreset,
        noiseSuppression: Boolean,
        isInitiator: Boolean,
        pinnedPeerDtlsFingerprint: String? = null
    ) {
        releaseSession()
        ensureFactory(noiseSuppression)
        expectedPeerDtlsFingerprint = pinnedPeerDtlsFingerprint?.takeIf { it.isNotBlank() }

        val rtcConfig = PeerConnection.RTCConfiguration(STUN_SERVERS).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            enableDscp = true
        }

        val pc = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) {
                    iceGatheringDeferred?.complete(Unit)
                }
            }

            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate?.let { _localIceCandidates.tryEmit(it) }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}

            override fun onDataChannel(channel: DataChannel?) {
                channel?.let { attachDataChannel(it) }
            }

            override fun onRenegotiationNeeded() {}

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is VideoTrack) {
                    remoteVideoTrack = track
                    track.setEnabled(true)
                    remoteSink?.let { track.addSink(it) }
                    _hasRemoteVideo.value = true
                }
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    remoteVideoTrack = track
                    track.setEnabled(true)
                    remoteSink?.let { track.addSink(it) }
                    _hasRemoteVideo.value = true
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                if (newState != null) {
                    _connectionState.value = newState
                    if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
                        startStatsPolling()
                    }
                }
            }
        }) ?: throw IllegalStateException("Unable to initialize WebRTC PeerConnection")

        peerConnection = pc

        // 1. Local Audio Track with AEC/NS/AGC
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", noiseSuppression.toString()))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", noiseSuppression.toString()))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", noiseSuppression.toString()))
        }
        val aSource = factory!!.createAudioSource(audioConstraints)
        audioSource = aSource
        val aTrack = factory!!.createAudioTrack("pulsecall_audio_0", aSource)
        aTrack.setEnabled(true)
        localAudioTrack = aTrack
        pc.addTrack(aTrack, listOf("pulsecall_stream"))

        // 2. Local Video Track at Maximum Hardware Resolution & FPS
        if (isVideoCall) {
            attachCameraVideoTrack(pc, videoPreset)
        }

        // 3. Encrypted P2P DataChannel (initiator creates it; responder receives in onDataChannel)
        if (isInitiator) {
            val dcInit = DataChannel.Init().apply {
                ordered = true
            }
            pc.createDataChannel(DATA_CHANNEL_LABEL, dcInit)?.let { attachDataChannel(it) }
        }
    }

    private fun attachCameraVideoTrack(pc: PeerConnection, preset: VideoQualityPreset) {
        val enumerator = Camera2Enumerator(context.applicationContext)
        val deviceNames = enumerator.deviceNames
        val frontCamera = deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
        val backCamera = deviceNames.firstOrNull { enumerator.isBackFacing(it) }
        val chosenCamera = frontCamera ?: backCamera ?: return
        currentIsFrontCamera = (chosenCamera == frontCamera)
        _isFrontCamera.value = currentIsFrontCamera

        val profile = CameraCapabilityHelper.selectBestProfile(context, chosenCamera, preset)
        _videoTelemetry.value = VideoTelemetry(
            captureLabel = profile.label,
            actualResolution = "${profile.width}x${profile.height}",
            actualFps = profile.fps
        )

        val capturer = enumerator.createCapturer(chosenCamera, null) ?: return
        videoCapturer = capturer

        val vSource = factory!!.createVideoSource(capturer.isScreencast)
        videoSource = vSource
        val helper = SurfaceTextureHelper.create("PulseCallCaptureThread", eglBase.eglBaseContext)
        surfaceTextureHelper = helper
        capturer.initialize(helper, context.applicationContext, vSource.capturerObserver)
        try {
            capturer.startCapture(profile.width, profile.height, profile.fps)
        } catch (e: Exception) {
            Log.w(TAG, "Max capture ${profile.width}x${profile.height}@${profile.fps} fallback to 1080p@30", e)
            try {
                capturer.startCapture(1280, 720, 30)
            } catch (_: Exception) {
            }
        }

        val vTrack = factory!!.createVideoTrack("pulsecall_video_0", vSource)
        vTrack.setEnabled(true)
        localVideoTrack = vTrack
        localSink?.let { vTrack.addSink(it) }

        val sender = pc.addTrack(vTrack, listOf("pulsecall_stream"))
        videoSender = sender
        configureAdaptiveHighQualityEncoding(sender, profile)
    }

    private fun configureAdaptiveHighQualityEncoding(sender: RtpSender?, profile: CameraCaptureProfile) {
        if (sender == null) return
        try {
            val params = sender.parameters
            params.degradationPreference = RtpParameters.DegradationPreference.BALANCED
            params.encodings.forEach { encoding ->
                encoding.maxBitrateBps = profile.maxBitrateBps
                encoding.minBitrateBps = 300_000
                encoding.maxFramerate = profile.fps
            }
            sender.parameters = params
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply high bitrate encoding parameters: ${e.message}")
        }
    }

    private fun attachDataChannel(channel: DataChannel) {
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                _isDataChannelOpen.value = (channel.state() == DataChannel.State.OPEN)
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                val text = String(bytes, Charsets.UTF_8)
                _dataChannelMessages.tryEmit(text)
            }
        })
        _isDataChannelOpen.value = (channel.state() == DataChannel.State.OPEN)
    }

    fun sendDataChannelText(text: String): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val bytes = text.toByteArray(Charsets.UTF_8)
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    /**
     * Creates an SDP Offer and optionally waits for full ICE gathering (used for serverless QR / Invite Codes).
     */
    suspend fun createOffer(waitForFullIce: Boolean, isVideoCall: Boolean): String? {
        val pc = peerConnection ?: return null
        iceGatheringDeferred = CompletableDeferred()
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", isVideoCall.toString()))
        }
        val offer = createSdpSuspend { observer -> pc.createOffer(observer, constraints) } ?: return null
        val setOk = setLocalDescriptionSuspend(pc, offer)
        if (!setOk) return null

        if (waitForFullIce) {
            withTimeoutOrNull(2600L) { iceGatheringDeferred?.await() }
        }
        val finalSdp = pc.localDescription?.description ?: offer.description
        localDtlsFingerprint = CryptoManager.extractDtlsFingerprint(finalSdp)
        return finalSdp
    }

    /**
     * Sets a remote Offer SDP (verifying pinned DTLS fingerprint if expected) and creates an Answer SDP.
     */
    suspend fun acceptOfferAndCreateAnswer(
        remoteOfferSdp: String,
        waitForFullIce: Boolean,
        isVideoCall: Boolean
    ): String? {
        val pc = peerConnection ?: return null
        val remoteFp = CryptoManager.extractDtlsFingerprint(remoteOfferSdp)
        if (expectedPeerDtlsFingerprint != null && remoteFp.isNotBlank() &&
            !expectedPeerDtlsFingerprint.equals(remoteFp, ignoreCase = true)
        ) {
            Log.e(TAG, "SECURITY VIOLATION: Remote DTLS fingerprint mismatch! Dropping connection.")
            return null
        }
        remoteDtlsFingerprint = remoteFp

        val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, remoteOfferSdp)
        if (!setRemoteDescriptionSuspend(pc, remoteDesc)) return null

        iceGatheringDeferred = CompletableDeferred()
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", isVideoCall.toString()))
        }
        val answer = createSdpSuspend { observer -> pc.createAnswer(observer, constraints) } ?: return null
        if (!setLocalDescriptionSuspend(pc, answer)) return null

        if (waitForFullIce) {
            withTimeoutOrNull(2600L) { iceGatheringDeferred?.await() }
        }
        val finalSdp = pc.localDescription?.description ?: answer.description
        localDtlsFingerprint = CryptoManager.extractDtlsFingerprint(finalSdp)
        return finalSdp
    }

    /**
     * Completes the caller side by setting the responder's SDP Answer (with DTLS pinning check).
     */
    suspend fun setRemoteAnswer(remoteAnswerSdp: String, expectedDtlsFp: String? = null): Boolean {
        val pc = peerConnection ?: return false
        val actualFp = CryptoManager.extractDtlsFingerprint(remoteAnswerSdp)
        if (!expectedDtlsFp.isNullOrBlank() && actualFp.isNotBlank() &&
            !expectedDtlsFp.equals(actualFp, ignoreCase = true)
        ) {
            Log.e(TAG, "SECURITY VIOLATION: Answer DTLS fingerprint mismatch!")
            return false
        }
        remoteDtlsFingerprint = actualFp
        return setRemoteDescriptionSuspend(
            pc,
            SessionDescription(SessionDescription.Type.ANSWER, remoteAnswerSdp)
        )
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidateSdp: String) {
        try {
            peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidateSdp))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to add ICE candidate: ${e.message}")
        }
    }

    fun setAudioMuted(muted: Boolean) {
        localAudioTrack?.setEnabled(!muted)
    }

    fun setVideoEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
    }

    fun switchCamera() {
        videoCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                currentIsFrontCamera = isFront
                _isFrontCamera.value = isFront
            }
            override fun onCameraSwitchError(errorDescription: String?) {
                Log.w(TAG, "Camera switch error: $errorDescription")
            }
        })
    }

    fun attachLocalSink(sink: VideoSink?) {
        localSink?.let { old -> localVideoTrack?.removeSink(old) }
        localSink = sink
        sink?.let { localVideoTrack?.addSink(it) }
    }

    fun attachRemoteSink(sink: VideoSink?) {
        remoteSink?.let { old -> remoteVideoTrack?.removeSink(old) }
        remoteSink = sink
        sink?.let { remoteVideoTrack?.addSink(it) }
    }

    private fun startStatsPolling() {
        if (statsPollingActive) return
        statsPollingActive = true
        scope.launch {
            while (statsPollingActive && peerConnection != null) {
                try {
                    peerConnection?.getStats { report ->
                        report.statsMap.values.forEach { stat ->
                            if (stat.type == "outbound-rtp" && stat.members["kind"] == "video") {
                                val w = (stat.members["frameWidth"] as? Number)?.toInt() ?: 0
                                val h = (stat.members["frameHeight"] as? Number)?.toInt() ?: 0
                                val fps = (stat.members["framesPerSecond"] as? Number)?.toInt() ?: 0
                                if (w > 0 && h > 0) {
                                    val quality = if (fps >= 50) "${h}p • ${fps}fps" else "${h}p • ${fps.coerceAtLeast(1)}fps"
                                    _videoTelemetry.value = _videoTelemetry.value.copy(
                                        captureLabel = quality,
                                        actualResolution = "${w}x${h}",
                                        actualFps = fps,
                                        connectionQuality = "E2EE DTLS-SRTP"
                                    )
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
                delay(2000L)
            }
        }
    }

    fun releaseSession() {
        statsPollingActive = false
        _hasRemoteVideo.value = false
        _isDataChannelOpen.value = false
        _connectionState.value = PeerConnection.PeerConnectionState.CLOSED
        expectedPeerDtlsFingerprint = null
        localDtlsFingerprint = ""
        remoteDtlsFingerprint = ""

        try {
            videoCapturer?.stopCapture()
        } catch (_: Exception) {
        }
        try {
            videoCapturer?.dispose()
        } catch (_: Exception) {
        }
        videoCapturer = null

        try {
            localSink?.let { localVideoTrack?.removeSink(it) }
            remoteSink?.let { remoteVideoTrack?.removeSink(it) }
        } catch (_: Exception) {
        }
        localVideoTrack?.dispose()
        localVideoTrack = null
        remoteVideoTrack = null

        videoSource?.dispose()
        videoSource = null
        surfaceTextureHelper?.dispose()
        surfaceTextureHelper = null

        localAudioTrack?.dispose()
        localAudioTrack = null
        audioSource?.dispose()
        audioSource = null

        try {
            dataChannel?.close()
            dataChannel?.dispose()
        } catch (_: Exception) {
        }
        dataChannel = null

        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {
        }
        peerConnection = null
        videoSender = null
    }

    fun disposeCompletely() {
        releaseSession()
        factory?.dispose()
        factory = null
        eglBase.release()
    }

    private suspend fun createSdpSuspend(block: (SdpObserver) -> Unit): SessionDescription? {
        val deferred = CompletableDeferred<SessionDescription?>()
        block(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                deferred.complete(desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "SDP create failed: $error")
                deferred.complete(null)
            }
            override fun onSetFailure(error: String?) {}
        })
        return deferred.await()
    }

    private suspend fun setLocalDescriptionSuspend(pc: PeerConnection, desc: SessionDescription): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pc.setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onSetSuccess() { deferred.complete(true) }
            override fun onCreateFailure(p0: String?) {}
            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setLocalDescription failed: $error")
                deferred.complete(false)
            }
        }, desc)
        return deferred.await()
    }

    private suspend fun setRemoteDescriptionSuspend(pc: PeerConnection, desc: SessionDescription): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pc.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onSetSuccess() { deferred.complete(true) }
            override fun onCreateFailure(p0: String?) {}
            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setRemoteDescription failed: $error")
                deferred.complete(false)
            }
        }, desc)
        return deferred.await()
    }
}
