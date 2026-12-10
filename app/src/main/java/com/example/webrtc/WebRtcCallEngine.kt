package com.example.webrtc

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.Log
import com.example.crypto.CryptoManager
import com.example.data.local.FpsOption
import com.example.data.local.ResolutionOption
import com.example.diagnostics.AppDiagnosticsLogger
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
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

data class VideoTelemetry(
    val captureLabel: String = "1080p • 60fps",
    val actualResolution: String = "",
    val actualFps: Int = 0,
    val pingRttMs: Int = -1,
    val isScreenSharing: Boolean = false,
    val connectionQuality: String = "E2EE DTLS-SRTP"
)

/**
 * High-bitrate, crash-safe peer-to-peer WebRTC engine supporting:
 * - Explicit Resolution (480p -> 4K / Device Max) & FPS (30 / 60 / 120 FPS)
 * - MAINTAIN_RESOLUTION degradation preference + SDP bitrate patching
 * - Live seamless camera <-> high-FPS ScreenCapturerAndroid track swapping
 * - Android 10+ system audio capture via SystemAudioMixer
 * - PeerConnection-first teardown order with session tokens for crash-free back-to-back calls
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
    val systemAudioMixer = SystemAudioMixer()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessionSeq = AtomicInteger(0)

    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null

    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var remoteAudioTrack: AudioTrack? = null

    private var cameraVideoSource: VideoSource? = null
    private var cameraVideoTrack: VideoTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var cameraTextureHelper: SurfaceTextureHelper? = null

    private var screenVideoSource: VideoSource? = null
    private var screenVideoTrack: VideoTrack? = null
    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenTextureHelper: SurfaceTextureHelper? = null

    private var videoSender: RtpSender? = null
    private var localSink: VideoSink? = null
    private var remoteSink: VideoSink? = null
    private var remoteVideoTrack: VideoTrack? = null

    private var activeCameraId: String? = null
    private var currentIsFrontCamera = true
    private var currentAdaptiveBitrate = true
    private var currentCameraResolution = ResolutionOption.AUTO
    private var currentCameraFps = FpsOption.FPS_60
    private var currentScreenResolution = ResolutionOption.P1080
    private var currentScreenFps = FpsOption.FPS_60
    private var iceGatheringDeferred: CompletableDeferred<Unit>? = null
    private var statsPollingActive = false

    private val _connectionState = MutableStateFlow(PeerConnection.PeerConnectionState.NEW)
    val connectionState: StateFlow<PeerConnection.PeerConnectionState> = _connectionState.asStateFlow()

    private val _hasRemoteVideo = MutableStateFlow(false)
    val hasRemoteVideo: StateFlow<Boolean> = _hasRemoteVideo.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _isScreenSharing = MutableStateFlow(false)
    val isScreenSharing: StateFlow<Boolean> = _isScreenSharing.asStateFlow()

    private val _videoTelemetry = MutableStateFlow(VideoTelemetry())
    val videoTelemetry: StateFlow<VideoTelemetry> = _videoTelemetry.asStateFlow()

    private val _localIceCandidates = MutableSharedFlow<IceCandidate>(extraBufferCapacity = 64)
    val localIceCandidates: SharedFlow<IceCandidate> = _localIceCandidates.asSharedFlow()

    private val _dataChannelMessages = MutableSharedFlow<String>(extraBufferCapacity = 128)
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

        val useHwAec = noiseSuppression && JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()
        val useHwNs = noiseSuppression && JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()
        val voiceAudioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val audioModule = JavaAudioDeviceModule.builder(context.applicationContext)
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioAttributes(voiceAudioAttrs)
            .setUseHardwareAcousticEchoCanceler(useHwAec)
            .setUseHardwareNoiseSuppressor(useHwNs)
            .setUseStereoInput(false)
            .setUseStereoOutput(false)
            .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                    AppDiagnosticsLogger.logError("Audio", "AudioRecord init error: $errorMessage")
                }
                override fun onWebRtcAudioRecordStartError(
                    errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                    errorMessage: String?
                ) {
                    AppDiagnosticsLogger.logError("Audio", "AudioRecord start error ($errorCode): $errorMessage")
                }
                override fun onWebRtcAudioRecordError(errorMessage: String?) {
                    AppDiagnosticsLogger.logError("Audio", "AudioRecord runtime error: $errorMessage")
                }
            })
            .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                    AppDiagnosticsLogger.logError("Audio", "AudioTrack init error: $errorMessage")
                }
                override fun onWebRtcAudioTrackStartError(
                    errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                    errorMessage: String?
                ) {
                    AppDiagnosticsLogger.logError("Audio", "AudioTrack start error ($errorCode): $errorMessage")
                }
                override fun onWebRtcAudioTrackError(errorMessage: String?) {
                    AppDiagnosticsLogger.logError("Audio", "AudioTrack runtime error: $errorMessage")
                }
            })
            .createAudioDeviceModule()

        audioDeviceModule = audioModule
        audioModule.setSpeakerMute(false)
        audioModule.setMicrophoneMute(false)

        val encoderFactory = DefaultVideoEncoderFactory(
            eglBase.eglBaseContext,
            true,
            true
        )
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    fun startSession(
        isVideoCall: Boolean,
        cameraResolution: ResolutionOption,
        cameraFps: FpsOption,
        adaptiveBitrate: Boolean,
        noiseSuppression: Boolean,
        isInitiator: Boolean,
        pinnedPeerDtlsFingerprint: String? = null
    ): Int {
        releaseSession()
        val token = sessionSeq.incrementAndGet()
        ensureFactory(noiseSuppression)
        expectedPeerDtlsFingerprint = pinnedPeerDtlsFingerprint?.takeIf { it.isNotBlank() }
        currentCameraResolution = cameraResolution
        currentCameraFps = cameraFps
        currentAdaptiveBitrate = adaptiveBitrate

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
                if (sessionSeq.get() != token) return
                if (state == PeerConnection.IceGatheringState.COMPLETE) {
                    iceGatheringDeferred?.complete(Unit)
                }
            }

            override fun onIceCandidate(candidate: IceCandidate?) {
                if (sessionSeq.get() != token) return
                candidate?.let { _localIceCandidates.tryEmit(it) }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}

            override fun onDataChannel(channel: DataChannel?) {
                if (sessionSeq.get() != token) return
                channel?.let { attachDataChannel(it, token) }
            }

            override fun onRenegotiationNeeded() {}

            override fun onTrack(transceiver: RtpTransceiver?) {
                if (sessionSeq.get() != token) return
                val track = transceiver?.receiver?.track()
                when (track) {
                    is VideoTrack -> {
                        remoteVideoTrack = track
                        track.setEnabled(true)
                        remoteSink?.let { track.addSink(it) }
                        _hasRemoteVideo.value = true
                    }
                    is AudioTrack -> {
                        remoteAudioTrack = track
                        track.setEnabled(true)
                        try { track.setVolume(1.5) } catch (_: Exception) {}
                        try { audioDeviceModule?.setSpeakerMute(false) } catch (_: Exception) {}
                    }
                }
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                if (sessionSeq.get() != token) return
                val track = receiver?.track()
                when (track) {
                    is VideoTrack -> {
                        remoteVideoTrack = track
                        track.setEnabled(true)
                        remoteSink?.let { track.addSink(it) }
                        _hasRemoteVideo.value = true
                    }
                    is AudioTrack -> {
                        remoteAudioTrack = track
                        track.setEnabled(true)
                        try { track.setVolume(1.5) } catch (_: Exception) {}
                        try { audioDeviceModule?.setSpeakerMute(false) } catch (_: Exception) {}
                    }
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                if (sessionSeq.get() != token || newState == null) return
                _connectionState.value = newState
                if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
                    try {
                        audioDeviceModule?.setSpeakerMute(false)
                        remoteAudioTrack?.setEnabled(true)
                        remoteAudioTrack?.setVolume(1.5)
                    } catch (_: Exception) {}
                    startStatsPolling(token)
                }
            }
        }) ?: throw IllegalStateException("Unable to initialize WebRTC PeerConnection")

        peerConnection = pc
        try {
            audioDeviceModule?.setSpeakerMute(false)
            audioDeviceModule?.setMicrophoneMute(false)
        } catch (_: Exception) {}

        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", noiseSuppression.toString()))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", noiseSuppression.toString()))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", noiseSuppression.toString()))
            mandatory.add(MediaConstraints.KeyValuePair("googTypingNoiseDetection", "true"))
        }
        val aSource = factory!!.createAudioSource(audioConstraints)
        audioSource = aSource
        val aTrack = factory!!.createAudioTrack("ourcall_audio_$token", aSource)
        aTrack.setEnabled(true)
        localAudioTrack = aTrack
        pc.addTrack(aTrack, listOf("ourcall_stream"))

        if (isVideoCall) {
            attachCameraVideoTrack(pc, cameraResolution, cameraFps, adaptiveBitrate, token)
        }

        if (isInitiator) {
            val dcInit = DataChannel.Init().apply { ordered = true }
            pc.createDataChannel(DATA_CHANNEL_LABEL, dcInit)?.let { attachDataChannel(it, token) }
        }
        return token
    }

    private fun attachCameraVideoTrack(
        pc: PeerConnection,
        resolution: ResolutionOption,
        fpsOption: FpsOption,
        adaptiveBitrate: Boolean,
        token: Int
    ) {
        val enumerator = Camera2Enumerator(context.applicationContext)
        val deviceNames = enumerator.deviceNames
        val frontCamera = deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
        val backCamera = deviceNames.firstOrNull { enumerator.isBackFacing(it) }
        val chosenCamera = frontCamera ?: backCamera ?: return
        activeCameraId = chosenCamera
        currentIsFrontCamera = (chosenCamera == frontCamera)
        _isFrontCamera.value = currentIsFrontCamera

        val profile = CameraCapabilityHelper.selectProfileForOptions(context, chosenCamera, resolution, fpsOption)
        _videoTelemetry.value = _videoTelemetry.value.copy(
            captureLabel = profile.label,
            actualResolution = "${profile.width}x${profile.height}",
            actualFps = profile.fps,
            isScreenSharing = false
        )

        val capturer = enumerator.createCapturer(chosenCamera, null) ?: return
        cameraCapturer = capturer

        val vSource = factory!!.createVideoSource(false)
        cameraVideoSource = vSource
        val helper = SurfaceTextureHelper.create("OurCallCam_$token", eglBase.eglBaseContext)
        cameraTextureHelper = helper
        capturer.initialize(helper, context.applicationContext, vSource.capturerObserver)
        try {
            capturer.startCapture(profile.width, profile.height, profile.fps)
        } catch (e: Exception) {
            Log.w(TAG, "Capture ${profile.width}x${profile.height}@${profile.fps} fallback to 720p@30", e)
            try {
                capturer.startCapture(1280, 720, 30)
            } catch (_: Exception) {
            }
        }

        val vTrack = factory!!.createVideoTrack("ourcall_cam_$token", vSource)
        vTrack.setEnabled(true)
        cameraVideoTrack = vTrack
        localSink?.let { vTrack.addSink(it) }

        val sender = pc.addTrack(vTrack, listOf("ourcall_stream"))
        videoSender = sender
        configureHighQualityEncoding(sender, profile, adaptiveBitrate)
    }

    /**
     * Dynamically adjusts live camera or screen-share capture quality mid-call.
     */
    fun updateCaptureQuality(
        resolution: ResolutionOption,
        fpsOption: FpsOption,
        adaptiveBitrate: Boolean
    ) {
        currentAdaptiveBitrate = adaptiveBitrate
        if (_isScreenSharing.value) {
            currentScreenResolution = resolution
            currentScreenFps = fpsOption
            val profile = CameraCapabilityHelper.screenProfileForOptions(context, resolution, fpsOption)
            try {
                screenCapturer?.changeCaptureFormat(profile.width, profile.height, profile.fps)
            } catch (_: Exception) {
            }
            configureHighQualityEncoding(videoSender, profile, adaptiveBitrate)
            _videoTelemetry.value = _videoTelemetry.value.copy(
                captureLabel = profile.label,
                actualResolution = "${profile.width}x${profile.height}",
                actualFps = profile.fps,
                isScreenSharing = true
            )
        } else {
            currentCameraResolution = resolution
            currentCameraFps = fpsOption
            val profile = CameraCapabilityHelper.selectProfileForOptions(context, activeCameraId, resolution, fpsOption)
            try {
                cameraCapturer?.changeCaptureFormat(profile.width, profile.height, profile.fps)
            } catch (_: Exception) {
            }
            configureHighQualityEncoding(videoSender, profile, adaptiveBitrate)
            _videoTelemetry.value = _videoTelemetry.value.copy(
                captureLabel = profile.label,
                actualResolution = "${profile.width}x${profile.height}",
                actualFps = profile.fps,
                isScreenSharing = false
            )
        }
    }

    /**
     * Starts high-FPS Screen Sharing (up to 120 FPS) using ScreenCapturerAndroid and
     * swaps the live RTP sender track seamlessly without dropping the call.
     */
    fun startScreenShare(
        projectionIntent: Intent,
        resolution: ResolutionOption,
        fpsOption: FpsOption,
        onProjectionStopped: () -> Unit
    ): Boolean {
        val pc = peerConnection ?: return false
        val f = factory ?: return false
        stopScreenShareInternal(restoreCamera = false)

        currentScreenResolution = resolution
        currentScreenFps = fpsOption
        val profile = CameraCapabilityHelper.screenProfileForOptions(context, resolution, fpsOption)

        return try {
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    stopScreenShare()
                    onProjectionStopped()
                }
            }
            val capturer = ScreenCapturerAndroid(projectionIntent, callback)
            screenCapturer = capturer

            val sSource = f.createVideoSource(true)
            screenVideoSource = sSource
            val helper = SurfaceTextureHelper.create("OurCallScreen_${sessionSeq.get()}", eglBase.eglBaseContext)
            screenTextureHelper = helper
            capturer.initialize(helper, context.applicationContext, sSource.capturerObserver)
            capturer.startCapture(profile.width, profile.height, profile.fps)

            // Attach Android 10+ system audio capture to the underlying MediaProjection
            try {
                systemAudioMixer.start(capturer.mediaProjection)
            } catch (_: Exception) {
            }

            val sTrack = f.createVideoTrack("ourcall_screen_${sessionSeq.get()}", sSource)
            sTrack.setEnabled(true)
            screenVideoTrack = sTrack

            // Pause camera while screen-sharing to save battery & ensure strict PiP face replacement
            try {
                cameraCapturer?.stopCapture()
            } catch (_: Exception) {
            }
            cameraVideoTrack?.setEnabled(false)

            val sender = videoSender
            if (sender != null) {
                sender.setTrack(sTrack, false)
                configureHighQualityEncoding(sender, profile, currentAdaptiveBitrate)
            } else {
                val newSender = pc.addTrack(sTrack, listOf("ourcall_stream"))
                videoSender = newSender
                configureHighQualityEncoding(newSender, profile, currentAdaptiveBitrate)
            }

            _isScreenSharing.value = true
            _videoTelemetry.value = _videoTelemetry.value.copy(
                captureLabel = profile.label,
                actualResolution = "${profile.width}x${profile.height}",
                actualFps = profile.fps,
                isScreenSharing = true
            )
            true
        } catch (e: Exception) {
            Log.e(TAG, "Screen share failed: ${e.message}", e)
            stopScreenShareInternal(restoreCamera = true)
            false
        }
    }

    fun stopScreenShare() {
        stopScreenShareInternal(restoreCamera = true)
    }

    private fun stopScreenShareInternal(restoreCamera: Boolean) {
        systemAudioMixer.stop()
        if (restoreCamera && cameraVideoTrack != null) {
            try {
                val profile = CameraCapabilityHelper.selectProfileForOptions(
                    context, activeCameraId, currentCameraResolution, currentCameraFps
                )
                cameraVideoTrack?.setEnabled(true)
                cameraCapturer?.startCapture(profile.width, profile.height, profile.fps)
                videoSender?.setTrack(cameraVideoTrack, false)
                configureHighQualityEncoding(videoSender, profile, currentAdaptiveBitrate)
                _videoTelemetry.value = _videoTelemetry.value.copy(
                    captureLabel = profile.label,
                    actualResolution = "${profile.width}x${profile.height}",
                    actualFps = profile.fps,
                    isScreenSharing = false
                )
            } catch (e: Exception) {
                Log.w(TAG, "Restoring camera after screen share warning: ${e.message}")
            }
        }
        try { screenCapturer?.stopCapture() } catch (_: Exception) {}
        try { screenCapturer?.dispose() } catch (_: Exception) {}
        screenCapturer = null
        try { screenVideoTrack?.dispose() } catch (_: Exception) {}
        screenVideoTrack = null
        try { screenVideoSource?.dispose() } catch (_: Exception) {}
        screenVideoSource = null
        try { screenTextureHelper?.dispose() } catch (_: Exception) {}
        screenTextureHelper = null
        _isScreenSharing.value = false
    }

    private fun configureHighQualityEncoding(
        sender: RtpSender?,
        profile: CameraCaptureProfile,
        adaptiveBitrate: Boolean
    ) {
        if (sender == null) return
        try {
            val params = sender.parameters
            params.degradationPreference = if (adaptiveBitrate) {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            } else {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            }
            params.encodings.forEach { encoding ->
                encoding.maxBitrateBps = profile.maxBitrateBps
                encoding.minBitrateBps = if (adaptiveBitrate) 450_000 else (profile.maxBitrateBps / 2)
                encoding.maxFramerate = profile.fps
            }
            sender.parameters = params
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply high bitrate encoding parameters: ${e.message}")
        }
    }

    private fun patchHighBitrateSdp(sdp: String): String {
        val maxKbps = (currentCameraResolution.maxBitrateBps / 1000).coerceIn(2500, 18000)
        val lines = sdp.split("\r\n").toMutableList()
        val videoIndex = lines.indexOfFirst { it.startsWith("m=video ") }
        if (videoIndex >= 0) {
            val cLineIndex = ((videoIndex + 1)..(videoIndex + 4).coerceAtMost(lines.lastIndex))
                .firstOrNull { lines[it].startsWith("c=IN") } ?: videoIndex
            val hasBas = lines.drop(videoIndex).take(8).any { it.startsWith("b=AS:") }
            if (!hasBas) {
                lines.add(cLineIndex + 1, "b=AS:$maxKbps")
            }
        }
        return lines.joinToString("\r\n")
    }

    private fun attachDataChannel(channel: DataChannel, token: Int) {
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                if (sessionSeq.get() != token) return
                _isDataChannelOpen.value = (channel.state() == DataChannel.State.OPEN)
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (sessionSeq.get() != token) return
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                _dataChannelMessages.tryEmit(String(bytes, Charsets.UTF_8))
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

    suspend fun createOffer(waitForFullIce: Boolean, isVideoCall: Boolean): String? {
        val pc = peerConnection ?: return null
        iceGatheringDeferred = CompletableDeferred()
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", isVideoCall.toString()))
        }
        val rawOffer = createSdpSuspend { observer -> pc.createOffer(observer, constraints) } ?: return null
        val patchedOffer = SessionDescription(rawOffer.type, patchHighBitrateSdp(rawOffer.description))
        val setOk = setLocalDescriptionSuspend(pc, patchedOffer)
        if (!setOk) return null

        if (waitForFullIce) {
            withTimeoutOrNull(2600L) { iceGatheringDeferred?.await() }
        }
        val finalSdp = pc.localDescription?.description ?: patchedOffer.description
        localDtlsFingerprint = CryptoManager.extractDtlsFingerprint(finalSdp)
        return finalSdp
    }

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
        val rawAnswer = createSdpSuspend { observer -> pc.createAnswer(observer, constraints) } ?: return null
        val patchedAnswer = SessionDescription(rawAnswer.type, patchHighBitrateSdp(rawAnswer.description))
        if (!setLocalDescriptionSuspend(pc, patchedAnswer)) return null

        if (waitForFullIce) {
            withTimeoutOrNull(2600L) { iceGatheringDeferred?.await() }
        }
        val finalSdp = pc.localDescription?.description ?: patchedAnswer.description
        localDtlsFingerprint = CryptoManager.extractDtlsFingerprint(finalSdp)
        return finalSdp
    }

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
        try { audioDeviceModule?.setMicrophoneMute(muted) } catch (_: Exception) {}
    }

    fun setVideoEnabled(enabled: Boolean) {
        if (!_isScreenSharing.value) {
            cameraVideoTrack?.setEnabled(enabled)
        }
    }

    fun switchCamera() {
        if (_isScreenSharing.value) return
        cameraCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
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
        try { localSink?.let { old -> cameraVideoTrack?.removeSink(old) } } catch (_: Exception) {}
        localSink = sink
        try { sink?.let { cameraVideoTrack?.addSink(it) } } catch (_: Exception) {}
    }

    fun attachRemoteSink(sink: VideoSink?) {
        try { remoteSink?.let { old -> remoteVideoTrack?.removeSink(old) } } catch (_: Exception) {}
        remoteSink = sink
        try { sink?.let { remoteVideoTrack?.addSink(it) } } catch (_: Exception) {}
    }

    private fun startStatsPolling(token: Int) {
        if (statsPollingActive) return
        statsPollingActive = true
        scope.launch {
            while (statsPollingActive && sessionSeq.get() == token && peerConnection != null) {
                try {
                    peerConnection?.getStats { report ->
                        if (sessionSeq.get() != token) return@getStats
                        var rttMs = _videoTelemetry.value.pingRttMs
                        var updatedW = 0
                        var updatedH = 0
                        var updatedFps = 0
                        report.statsMap.values.forEach { stat ->
                            if (stat.type == "candidate-pair" && stat.members["state"] == "succeeded") {
                                val rttSec = (stat.members["currentRoundTripTime"] as? Number)?.toDouble()
                                if (rttSec != null && rttSec >= 0.0) {
                                    rttMs = (rttSec * 1000.0).toInt().coerceAtLeast(1)
                                }
                            }
                            if (stat.type == "outbound-rtp" && stat.members["kind"] == "video") {
                                updatedW = (stat.members["frameWidth"] as? Number)?.toInt() ?: 0
                                updatedH = (stat.members["frameHeight"] as? Number)?.toInt() ?: 0
                                updatedFps = (stat.members["framesPerSecond"] as? Number)?.toInt() ?: 0
                            }
                        }
                        if (updatedW > 0 && updatedH > 0) {
                            val prefix = if (_isScreenSharing.value) "Screen " else ""
                            val quality = "$prefix${minOf(updatedW, updatedH)}p • ${updatedFps.coerceAtLeast(1)}fps"
                            _videoTelemetry.value = _videoTelemetry.value.copy(
                                captureLabel = quality,
                                actualResolution = "${updatedW}x${updatedH}",
                                actualFps = updatedFps,
                                pingRttMs = rttMs,
                                isScreenSharing = _isScreenSharing.value,
                                connectionQuality = "E2EE DTLS-SRTP"
                            )
                        } else if (rttMs != _videoTelemetry.value.pingRttMs) {
                            _videoTelemetry.value = _videoTelemetry.value.copy(pingRttMs = rttMs)
                        }
                    }
                } catch (_: Exception) {
                }
                delay(2000L)
            }
        }
    }

    /**
     * Crash-safe PeerConnection-first teardown order:
     * 1. Invalidate session token & stop stats/system audio/sinks
     * 2. Close & dispose DataChannel + PeerConnection FIRST
     * 3. Stop & dispose capturers, video/audio tracks, sources, and SurfaceTextureHelpers
     */
    fun releaseSession() {
        sessionSeq.incrementAndGet()
        statsPollingActive = false
        _hasRemoteVideo.value = false
        _isDataChannelOpen.value = false
        _isScreenSharing.value = false
        _connectionState.value = PeerConnection.PeerConnectionState.CLOSED
        expectedPeerDtlsFingerprint = null
        localDtlsFingerprint = ""
        remoteDtlsFingerprint = ""

        systemAudioMixer.stop()

        try { localSink?.let { cameraVideoTrack?.removeSink(it) } } catch (_: Exception) {}
        try { remoteSink?.let { remoteVideoTrack?.removeSink(it) } } catch (_: Exception) {}
        remoteVideoTrack = null
        remoteAudioTrack = null

        // Step 1: Close & dispose DataChannel + PeerConnection FIRST so native senders release track refs
        try { dataChannel?.close() } catch (_: Exception) {}
        try { dataChannel?.dispose() } catch (_: Exception) {}
        dataChannel = null
        videoSender = null

        try { peerConnection?.close() } catch (_: Exception) {}
        try { peerConnection?.dispose() } catch (_: Exception) {}
        peerConnection = null

        // Step 2: Stop & dispose ScreenCapturer + CameraCapturer
        try { screenCapturer?.stopCapture() } catch (_: Exception) {}
        try { screenCapturer?.dispose() } catch (_: Exception) {}
        screenCapturer = null

        try { cameraCapturer?.stopCapture() } catch (_: Exception) {}
        try { cameraCapturer?.dispose() } catch (_: Exception) {}
        cameraCapturer = null

        // Step 3: Dispose Tracks, Sources, and SurfaceTextureHelpers cleanly
        try { screenVideoTrack?.dispose() } catch (_: Exception) {}
        screenVideoTrack = null
        try { screenVideoSource?.dispose() } catch (_: Exception) {}
        screenVideoSource = null
        try { screenTextureHelper?.dispose() } catch (_: Exception) {}
        screenTextureHelper = null

        try { cameraVideoTrack?.dispose() } catch (_: Exception) {}
        cameraVideoTrack = null
        try { cameraVideoSource?.dispose() } catch (_: Exception) {}
        cameraVideoSource = null
        try { cameraTextureHelper?.dispose() } catch (_: Exception) {}
        cameraTextureHelper = null

        try { localAudioTrack?.dispose() } catch (_: Exception) {}
        localAudioTrack = null
        try { audioSource?.dispose() } catch (_: Exception) {}
        audioSource = null
    }

    fun disposeCompletely() {
        releaseSession()
        try { factory?.dispose() } catch (_: Exception) {}
        factory = null
        try { audioDeviceModule?.release() } catch (_: Exception) {}
        audioDeviceModule = null
        try { eglBase.release() } catch (_: Exception) {}
    }

    private suspend fun createSdpSuspend(block: (SdpObserver) -> Unit): SessionDescription? {
        val deferred = CompletableDeferred<SessionDescription?>()
        block(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) { deferred.complete(desc) }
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
