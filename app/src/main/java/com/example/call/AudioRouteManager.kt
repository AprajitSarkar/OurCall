package com.example.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioEndpointType {
    SPEAKER,
    EARPIECE,
    WIRED_HEADSET,
    BLUETOOTH,
    USB_HEADSET
}

data class AudioEndpoint(
    val id: Int,
    val label: String,
    val type: AudioEndpointType,
    val isInputCapable: Boolean,
    val isOutputCapable: Boolean
)

data class AudioRouteState(
    val availableEndpoints: List<AudioEndpoint> = emptyList(),
    val activeEndpoint: AudioEndpoint? = null,
    val isSpeakerOn: Boolean = false
)

/**
 * Manages call audio input & output routing across Phone Earpiece, Speakerphone,
 * Wired/USB headsets, and multiple simultaneously connected Bluetooth earphones/mics.
 */
class AudioRouteManager(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isMonitoring = false

    private val _state = MutableStateFlow(AudioRouteState())
    val state: StateFlow<AudioRouteState> = _state.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshEndpoints()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshEndpoints()
        }
    }

    private var commDeviceListener: Any? = null
    private var audioFocusRequest: Any? = null
    private var preferSpeakerForCurrentCall = true
    private var lastSelectedEndpointId: Int? = null

    private fun requestVoiceAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun abandonVoiceAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let {
                    audioManager.abandonAudioFocusRequest(it)
                }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    fun startForCall(defaultToSpeaker: Boolean) {
        preferSpeakerForCurrentCall = defaultToSpeaker
        lastSelectedEndpointId = null
        requestVoiceAudioFocus()
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isMicrophoneMute = false
        } catch (_: Exception) {
        }
        if (!isMonitoring) {
            isMonitoring = true
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val listener = AudioManager.OnCommunicationDeviceChangedListener {
                    refreshEndpoints()
                }
                commDeviceListener = listener
                try {
                    audioManager.addOnCommunicationDeviceChangedListener(
                        { command -> mainHandler.post(command) },
                        listener
                    )
                } catch (_: Exception) {
                }
            }
        }
        applyPreferredRoute(defaultToSpeaker)
    }

    /**
     * Re-asserts MODE_IN_COMMUNICATION, unmuted mic, and the active communication device
     * once WebRTC transitions to CONNECTED so OEM audio policies never drop call audio.
     */
    fun ensureActiveRoute() {
        try {
            if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            audioManager.isMicrophoneMute = false
        } catch (_: Exception) {
        }
        val targetId = lastSelectedEndpointId
        if (targetId != null && targetId > 0) {
            selectEndpoint(targetId)
        } else {
            applyPreferredRoute(preferSpeakerForCurrentCall)
        }
    }

    private fun applyPreferredRoute(defaultToSpeaker: Boolean) {
        refreshEndpoints()
        val current = _state.value.availableEndpoints
        val preferred = current.firstOrNull {
            it.type == AudioEndpointType.BLUETOOTH ||
                it.type == AudioEndpointType.WIRED_HEADSET ||
                it.type == AudioEndpointType.USB_HEADSET
        } ?: if (defaultToSpeaker) {
            current.firstOrNull { it.type == AudioEndpointType.SPEAKER }
        } else {
            current.firstOrNull { it.type == AudioEndpointType.EARPIECE }
                ?: current.firstOrNull { it.type == AudioEndpointType.SPEAKER }
        }
        if (preferred != null && preferred.id > 0) {
            selectEndpoint(preferred.id)
        } else {
            setLegacySpeaker(defaultToSpeaker)
            refreshEndpoints()
        }
    }

    fun stopAfterCall() {
        if (isMonitoring) {
            isMonitoring = false
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Exception) {
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener)?.let {
                    try {
                        audioManager.removeOnCommunicationDeviceChangedListener(it)
                    } catch (_: Exception) {
                    }
                }
                commDeviceListener = null
                try {
                    audioManager.clearCommunicationDevice()
                } catch (_: Exception) {
                }
            } else {
                @Suppress("DEPRECATION")
                try {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                    audioManager.isSpeakerphoneOn = false
                } catch (_: Exception) {
                }
            }
        }
        try {
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {
        }
        abandonVoiceAudioFocus()
        lastSelectedEndpointId = null
        _state.value = AudioRouteState()
    }

    fun toggleSpeaker(): Boolean {
        refreshEndpoints()
        val currentlySpeaker = _state.value.isSpeakerOn
        val endpoints = _state.value.availableEndpoints
        if (currentlySpeaker) {
            val fallback = endpoints.firstOrNull {
                it.type == AudioEndpointType.BLUETOOTH ||
                    it.type == AudioEndpointType.WIRED_HEADSET ||
                    it.type == AudioEndpointType.USB_HEADSET ||
                    it.type == AudioEndpointType.EARPIECE
            }
            if (fallback != null) {
                selectEndpoint(fallback.id)
            } else {
                setLegacySpeaker(false)
            }
            return false
        } else {
            val speaker = endpoints.firstOrNull { it.type == AudioEndpointType.SPEAKER }
            if (speaker != null) {
                selectEndpoint(speaker.id)
            } else {
                setLegacySpeaker(true)
            }
            return true
        }
    }

    fun selectEndpoint(endpointId: Int) {
        lastSelectedEndpointId = endpointId
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val target = audioManager.availableCommunicationDevices.firstOrNull { it.id == endpointId }
            if (target != null) {
                try {
                    val ok = audioManager.setCommunicationDevice(target)
                    if (!ok && target.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        setLegacySpeaker(true)
                    }
                } catch (_: Exception) {
                    if (target.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        setLegacySpeaker(true)
                    }
                }
            } else {
                val fallback = _state.value.availableEndpoints.firstOrNull { it.id == endpointId }
                if (fallback?.type == AudioEndpointType.SPEAKER) setLegacySpeaker(true)
                else if (fallback?.type == AudioEndpointType.EARPIECE) setLegacySpeaker(false)
            }
        } else {
            val endpoint = _state.value.availableEndpoints.firstOrNull { it.id == endpointId }
            when (endpoint?.type) {
                AudioEndpointType.SPEAKER -> setLegacySpeaker(true)
                AudioEndpointType.BLUETOOTH -> {
                    @Suppress("DEPRECATION")
                    try {
                        audioManager.isSpeakerphoneOn = false
                        audioManager.startBluetoothSco()
                        audioManager.isBluetoothScoOn = true
                    } catch (_: Exception) {
                    }
                }
                else -> setLegacySpeaker(false)
            }
        }
        refreshEndpoints()
    }

    @Suppress("DEPRECATION")
    private fun setLegacySpeaker(enabled: Boolean) {
        try {
            if (enabled) {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }
            audioManager.isSpeakerphoneOn = enabled
        } catch (_: Exception) {
        }
    }

    fun refreshEndpoints() {
        val list = mutableListOf<AudioEndpoint>()
        var activeId: Int? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = try {
                audioManager.availableCommunicationDevices
            } catch (_: Exception) {
                emptyList()
            }
            val currentComm = try {
                audioManager.communicationDevice
            } catch (_: Exception) {
                null
            }
            activeId = currentComm?.id

            val inputs = try {
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { it.type }.toSet()
            } catch (_: Exception) {
                emptySet()
            }

            commDevices.forEach { dev ->
                val endpointType = mapDeviceType(dev.type) ?: return@forEach
                val friendlyName = buildFriendlyLabel(dev, endpointType)
                list.add(
                    AudioEndpoint(
                        id = dev.id,
                        label = friendlyName,
                        type = endpointType,
                        isInputCapable = dev.isSource || hasMatchingMic(dev.type, inputs),
                        isOutputCapable = true
                    )
                )
            }
        } else {
            val outputs = try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            } catch (_: Exception) {
                emptyArray()
            }
            val seenTypes = mutableSetOf<AudioEndpointType>()
            outputs.forEach { dev ->
                val endpointType = mapDeviceType(dev.type) ?: return@forEach
                if (endpointType == AudioEndpointType.BLUETOOTH || seenTypes.add(endpointType)) {
                    list.add(
                        AudioEndpoint(
                            id = dev.id,
                            label = buildFriendlyLabel(dev, endpointType),
                            type = endpointType,
                            isInputCapable = true,
                            isOutputCapable = true
                        )
                    )
                }
            }
            @Suppress("DEPRECATION")
            val activeType = when {
                audioManager.isBluetoothScoOn -> AudioEndpointType.BLUETOOTH
                audioManager.isSpeakerphoneOn -> AudioEndpointType.SPEAKER
                else -> AudioEndpointType.EARPIECE
            }
            activeId = list.firstOrNull { it.type == activeType }?.id
        }

        // Ensure Speaker & Earpiece are always cleanly represented even on emulators
        if (list.none { it.type == AudioEndpointType.SPEAKER }) {
            list.add(
                AudioEndpoint(
                    id = -1,
                    label = "Phone Speaker",
                    type = AudioEndpointType.SPEAKER,
                    isInputCapable = true,
                    isOutputCapable = true
                )
            )
        }
        if (list.none { it.type == AudioEndpointType.EARPIECE }) {
            list.add(
                AudioEndpoint(
                    id = -2,
                    label = "Phone Earpiece",
                    type = AudioEndpointType.EARPIECE,
                    isInputCapable = true,
                    isOutputCapable = true
                )
            )
        }

        val distinctSorted = list
            .distinctBy { "${it.type}_${it.label}_${it.id}" }
            .sortedBy {
                when (it.type) {
                    AudioEndpointType.BLUETOOTH -> 0
                    AudioEndpointType.WIRED_HEADSET -> 1
                    AudioEndpointType.USB_HEADSET -> 2
                    AudioEndpointType.SPEAKER -> 3
                    AudioEndpointType.EARPIECE -> 4
                }
            }

        val active = distinctSorted.firstOrNull { it.id == activeId }
            ?: distinctSorted.firstOrNull { it.type == AudioEndpointType.SPEAKER }
        val isSpeaker = active?.type == AudioEndpointType.SPEAKER

        _state.value = AudioRouteState(
            availableEndpoints = distinctSorted,
            activeEndpoint = active,
            isSpeakerOn = isSpeaker
        )
    }

    private fun mapDeviceType(type: Int): AudioEndpointType? {
        return when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioEndpointType.SPEAKER
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioEndpointType.EARPIECE
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> AudioEndpointType.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> AudioEndpointType.USB_HEADSET
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioEndpointType.BLUETOOTH
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    type == AudioDeviceInfo.TYPE_BLE_HEADSET
                ) {
                    AudioEndpointType.BLUETOOTH
                } else {
                    null
                }
            }
        }
    }

    private fun hasMatchingMic(outputType: Int, inputTypes: Set<Int>): Boolean {
        return when (outputType) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO in inputTypes
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioDeviceInfo.TYPE_WIRED_HEADSET in inputTypes
            AudioDeviceInfo.TYPE_USB_HEADSET -> AudioDeviceInfo.TYPE_USB_HEADSET in inputTypes
            else -> true
        }
    }

    private fun buildFriendlyLabel(dev: AudioDeviceInfo, type: AudioEndpointType): String {
        val product = dev.productName?.toString()?.trim().orEmpty()
        return when (type) {
            AudioEndpointType.SPEAKER -> "Speaker"
            AudioEndpointType.EARPIECE -> "Phone Earpiece"
            AudioEndpointType.WIRED_HEADSET ->
                if (product.isNotBlank() && !product.equals("Android", ignoreCase = true)) product else "Wired Headset"
            AudioEndpointType.USB_HEADSET ->
                if (product.isNotBlank()) product else "USB-C Audio"
            AudioEndpointType.BLUETOOTH ->
                if (product.isNotBlank()) product else "Bluetooth Audio"
        }
    }
}
