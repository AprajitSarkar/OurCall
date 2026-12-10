package com.example.webrtc

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android 10+ (API 29+) system playback audio capture engine using
 * [AudioPlaybackCaptureConfiguration] attached to the active [MediaProjection].
 * Gracefully no-ops on Android < 10 and cleans up immediately when screen sharing stops.
 */
class SystemAudioMixer {

    companion object {
        private const val TAG = "SystemAudioMixer"
        private const val SAMPLE_RATE = 48_000
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null

    private val _isCapturingSystemAudio = MutableStateFlow(false)
    val isCapturingSystemAudio: StateFlow<Boolean> = _isCapturingSystemAudio.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(mediaProjection: MediaProjection?, onPcmFrame: ((ShortArray, Int) -> Unit)? = null): Boolean {
        stop()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || mediaProjection == null) {
            return false
        }
        return try {
            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3840)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return false
            }

            audioRecord = record
            record.startRecording()
            _isCapturingSystemAudio.value = true

            captureJob = scope.launch {
                val frameBuf = ShortArray(960) // 20ms @ 48kHz
                while (isActive && _isCapturingSystemAudio.value) {
                    val read = try {
                        record.read(frameBuf, 0, frameBuf.size)
                    } catch (_: Exception) {
                        -1
                    }
                    if (read > 0) {
                        onPcmFrame?.invoke(frameBuf, read)
                    } else if (read < 0) {
                        break
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "System audio capture unavailable: ${e.message}")
            stop()
            false
        }
    }

    fun stop() {
        _isCapturingSystemAudio.value = false
        captureJob?.cancel()
        captureJob = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }
}
