package com.example.webrtc

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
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
import kotlin.math.abs

/**
 * Stateless per-packet 4-bit IMA-ADPCM audio codec for ultra-low-latency 48kHz screen-share audio.
 *
 * Each 20ms frame (960 PCM16 samples = 1920 bytes) compresses to 488 bytes (4:1 ratio, ~195 kbps),
 * with an embedded 8-byte header (4-byte sequence number + 2-byte initial predictor + 1-byte stepIndex
 * + 1-byte flags). Because every packet carries its own initial predictor/stepIndex, UDP/DataChannel
 * packet drops NEVER cause cumulative distortion on subsequent packets.
 */
object ScreenAudioCodec {
    const val SAMPLE_RATE = 48_000
    const val SAMPLES_PER_FRAME = 960 // 20ms @ 48kHz
    private const val HEADER_BYTES = 8

    private val INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    fun isNearSilence(pcm: ShortArray, count: Int): Boolean {
        var peak = 0
        val limit = count.coerceAtMost(pcm.size)
        for (i in 0 until limit) {
            val v = abs(pcm[i].toInt())
            if (v > peak) peak = v
            if (peak > 48) return false
        }
        return true
    }

    fun encode(pcm: ShortArray, count: Int, seq: Int): ByteArray {
        val safeCount = count.coerceIn(1, pcm.size)
        val remaining = safeCount - 1
        val payloadBytes = (remaining + 1) / 2
        val out = ByteArray(HEADER_BYTES + payloadBytes)

        var predictor = pcm[0].toInt()
        var stepIndex = 0

        // 4-byte sequence number (big-endian)
        out[0] = ((seq ushr 24) and 0xFF).toByte()
        out[1] = ((seq ushr 16) and 0xFF).toByte()
        out[2] = ((seq ushr 8) and 0xFF).toByte()
        out[3] = (seq and 0xFF).toByte()
        // 2-byte initial PCM sample (predictor)
        out[4] = ((predictor ushr 8) and 0xFF).toByte()
        out[5] = (predictor and 0xFF).toByte()
        // 1-byte stepIndex + 1-byte nibble parity flag
        out[6] = stepIndex.toByte()
        out[7] = (if (remaining % 2 == 1) 1 else 0).toByte()

        var outPos = HEADER_BYTES
        var packedByte = 0
        var highNibble = false

        for (i in 1 until safeCount) {
            val sample = pcm[i].toInt()
            val step = STEP_TABLE[stepIndex]
            var diff = sample - predictor
            var code = 0
            if (diff < 0) {
                code = 8
                diff = -diff
            }
            var vpDiff = step shr 3
            if (diff >= step) {
                code = code or 4
                diff -= step
                vpDiff += step
            }
            if (diff >= (step shr 1)) {
                code = code or 2
                diff -= (step shr 1)
                vpDiff += (step shr 1)
            }
            if (diff >= (step shr 2)) {
                code = code or 1
                vpDiff += (step shr 2)
            }

            predictor = if ((code and 8) != 0) predictor - vpDiff else predictor + vpDiff
            predictor = predictor.coerceIn(-32768, 32767)
            stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, 88)

            if (!highNibble) {
                packedByte = code and 0x0F
                highNibble = true
            } else {
                packedByte = packedByte or ((code and 0x0F) shl 4)
                out[outPos++] = packedByte.toByte()
                highNibble = false
            }
        }
        if (highNibble && outPos < out.size) {
            out[outPos] = packedByte.toByte()
        }
        return out
    }

    fun decode(packet: ByteArray): Pair<Int, ShortArray>? {
        if (packet.size <= HEADER_BYTES) return null
        val seq = ((packet[0].toInt() and 0xFF) shl 24) or
            ((packet[1].toInt() and 0xFF) shl 16) or
            ((packet[2].toInt() and 0xFF) shl 8) or
            (packet[3].toInt() and 0xFF)

        var predictor = ((packet[4].toInt() shl 8) or (packet[5].toInt() and 0xFF)).toShort().toInt()
        var stepIndex = (packet[6].toInt() and 0xFF).coerceIn(0, 88)
        val hasOddSample = (packet[7].toInt() and 1) == 1

        val payloadLen = packet.size - HEADER_BYTES
        val extraSamples = payloadLen * 2 - (if (hasOddSample) 1 else 0)
        val totalSamples = 1 + extraSamples
        val pcm = ShortArray(totalSamples)
        pcm[0] = predictor.toShort()

        var outIdx = 1
        for (i in HEADER_BYTES until packet.size) {
            val byteVal = packet[i].toInt() and 0xFF
            val lowCode = byteVal and 0x0F
            val highCode = (byteVal ushr 4) and 0x0F

            if (outIdx < totalSamples) {
                val step = STEP_TABLE[stepIndex]
                var vpDiff = step shr 3
                if ((lowCode and 4) != 0) vpDiff += step
                if ((lowCode and 2) != 0) vpDiff += (step shr 1)
                if ((lowCode and 1) != 0) vpDiff += (step shr 2)
                predictor = if ((lowCode and 8) != 0) predictor - vpDiff else predictor + vpDiff
                predictor = predictor.coerceIn(-32768, 32767)
                stepIndex = (stepIndex + INDEX_TABLE[lowCode]).coerceIn(0, 88)
                pcm[outIdx++] = predictor.toShort()
            }

            if (outIdx < totalSamples) {
                val step = STEP_TABLE[stepIndex]
                var vpDiff = step shr 3
                if ((highCode and 4) != 0) vpDiff += step
                if ((highCode and 2) != 0) vpDiff += (step shr 1)
                if ((highCode and 1) != 0) vpDiff += (step shr 2)
                predictor = if ((highCode and 8) != 0) predictor - vpDiff else predictor + vpDiff
                predictor = predictor.coerceIn(-32768, 32767)
                stepIndex = (stepIndex + INDEX_TABLE[highCode]).coerceIn(0, 88)
                pcm[outIdx++] = predictor.toShort()
            }
        }
        return seq to pcm
    }
}

/**
 * Android 10+ (API 29+) system playback audio capture & low-latency remote playback engine.
 * - Captures device audio (apps, media, games, YouTube, etc.) via [AudioPlaybackCaptureConfiguration]
 *   attached to the active [MediaProjection] and encodes 20ms frames for the WebRTC screen-audio channel.
 * - Plays received remote screen-share audio frames through a low-latency [AudioTrack] that mixes
 *   cleanly alongside WebRTC voice communication audio.
 */
class SystemAudioMixer {

    companion object {
        private const val TAG = "SystemAudioMixer"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null

    private var playbackTrack: AudioTrack? = null
    private var lastPlaybackSeq = -1
    private val playbackLock = Any()

    private val _isCapturingSystemAudio = MutableStateFlow(false)
    val isCapturingSystemAudio: StateFlow<Boolean> = _isCapturingSystemAudio.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(
        mediaProjection: MediaProjection?,
        onEncodedPacket: ((ByteArray) -> Unit)? = null
    ): Boolean {
        stopCapture()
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
                .setSampleRate(ScreenAudioCodec.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                ScreenAudioCodec.SAMPLE_RATE,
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
                val frameBuf = ShortArray(ScreenAudioCodec.SAMPLES_PER_FRAME)
                var seq = 0
                var silenceRun = 0
                while (isActive && _isCapturingSystemAudio.value) {
                    val read = try {
                        record.read(frameBuf, 0, frameBuf.size)
                    } catch (_: Exception) {
                        -1
                    }
                    if (read > 0) {
                        val silent = ScreenAudioCodec.isNearSilence(frameBuf, read)
                        if (silent) {
                            silenceRun++
                            // Send occasional keepalive silence frames then pause to save bandwidth
                            if (silenceRun > 5) continue
                        } else {
                            silenceRun = 0
                        }
                        val encoded = ScreenAudioCodec.encode(frameBuf, read, seq++)
                        onEncodedPacket?.invoke(encoded)
                    } else if (read < 0) {
                        break
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "System audio capture unavailable: ${e.message}")
            stopCapture()
            false
        }
    }

    fun playRemoteEncodedPacket(packet: ByteArray) {
        val decoded = ScreenAudioCodec.decode(packet) ?: return
        val (seq, pcm) = decoded
        synchronized(playbackLock) {
            // Drop stale out-of-order packets (allow wrap/reset on new share session)
            if (lastPlaybackSeq >= 0 && seq < lastPlaybackSeq && (lastPlaybackSeq - seq) < 50) {
                return
            }
            lastPlaybackSeq = seq
            val track = ensurePlaybackTrack() ?: return
            try {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    track.play()
                }
                track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
            } catch (e: Exception) {
                Log.w(TAG, "Screen audio playback write warning: ${e.message}")
            }
        }
    }

    private fun ensurePlaybackTrack(): AudioTrack? {
        playbackTrack?.let {
            if (it.state == AudioTrack.STATE_INITIALIZED) return it
        }
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                ScreenAudioCodec.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3840)

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val fmt = AudioFormat.Builder()
                .setSampleRate(ScreenAudioCodec.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()

            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(minBuf * 3)
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            val track = builder.build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                return null
            }
            track.play()
            playbackTrack = track
            track
        } catch (e: Exception) {
            Log.w(TAG, "Unable to initialize screen audio AudioTrack: ${e.message}")
            null
        }
    }

    fun stopCapture() {
        _isCapturingSystemAudio.value = false
        captureJob?.cancel()
        captureJob = null
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
    }

    fun stopPlayback() {
        synchronized(playbackLock) {
            lastPlaybackSeq = -1
            try { playbackTrack?.pause() } catch (_: Exception) {}
            try { playbackTrack?.flush() } catch (_: Exception) {}
            try { playbackTrack?.stop() } catch (_: Exception) {}
            try { playbackTrack?.release() } catch (_: Exception) {}
            playbackTrack = null
        }
    }

    fun stop() {
        stopCapture()
        stopPlayback()
    }
}
