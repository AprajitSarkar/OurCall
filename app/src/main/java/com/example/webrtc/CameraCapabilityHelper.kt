package com.example.webrtc

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Range
import android.util.Size
import com.example.data.local.VideoQualityPreset
import org.webrtc.VideoCapturer

data class CameraCaptureProfile(
    val width: Int,
    val height: Int,
    val fps: Int,
    val maxBitrateBps: Int,
    val label: String
)

/**
 * Modular video track source abstraction so Screen Sharing (MediaProjection)
 * can plug cleanly into the same WebRTC PeerConnection in the next release.
 */
interface VideoTrackSourceController {
    val isFrontCamera: Boolean
    val activeProfile: CameraCaptureProfile
    fun switchCamera(onSwitched: (Boolean) -> Unit = {})
    fun stopAndRelease()
}

/**
 * Inspects Android Camera2 hardware capabilities to select the maximum supported
 * resolution and frame rate (including 60fps / 120fps where hardware permits).
 */
object CameraCapabilityHelper {

    fun selectBestProfile(
        context: Context,
        cameraId: String?,
        preset: VideoQualityPreset
    ): CameraCaptureProfile {
        if (preset == VideoQualityPreset.DATA_SAVER) {
            return CameraCaptureProfile(
                width = 1280,
                height = 720,
                fps = 30,
                maxBitrateBps = 1_500_000,
                label = "720p • 30fps"
            )
        }

        val defaultProfile = CameraCaptureProfile(
            width = 1920,
            height = 1080,
            fps = 60,
            maxBitrateBps = 6_000_000,
            label = "1080p • 60fps"
        )

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return defaultProfile
        val targetId = cameraId ?: return defaultProfile

        return try {
            val chars = manager.getCameraCharacteristics(targetId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val fpsRanges: Array<Range<Int>> =
                chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                    ?: emptyArray()

            val maxHardwareFps = fpsRanges
                .maxOfOrNull { it.upper }
                ?.coerceIn(30, 120)
                ?: 30

            val supportedSizes: Array<Size> =
                map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()

            val targetMaxWidth = when (preset) {
                VideoQualityPreset.AUTO_MAX -> 3840 // Up to 4K UHD when camera supports it
                VideoQualityPreset.BALANCED_1080P -> 1920
                VideoQualityPreset.DATA_SAVER -> 1280
            }
            val targetMaxFps = when (preset) {
                VideoQualityPreset.AUTO_MAX -> maxHardwareFps // Up to 60/120fps
                VideoQualityPreset.BALANCED_1080P -> maxHardwareFps.coerceAtMost(60)
                VideoQualityPreset.DATA_SAVER -> 30
            }

            // Pick largest 16:9 or standard landscape capture size within target cap
            val bestSize = supportedSizes
                .filter { it.width <= targetMaxWidth && it.width >= 640 && it.height >= 480 }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: Size(1920, 1080)

            // Check high-speed video sizes for 120fps sensors when in AUTO_MAX
            val highSpeedFps = if (preset == VideoQualityPreset.AUTO_MAX) {
                try {
                    map?.highSpeedVideoFpsRanges
                        ?.maxOfOrNull { it.upper }
                        ?.coerceAtMost(120)
                        ?: targetMaxFps
                } catch (_: Exception) {
                    targetMaxFps
                }
            } else {
                targetMaxFps
            }

            val finalFps = maxOf(targetMaxFps, if (bestSize.width <= 1920) highSpeedFps else targetMaxFps)
                .coerceIn(30, 120)

            val bitrateBps = when {
                bestSize.width >= 3840 -> 12_000_000
                bestSize.width >= 1920 && finalFps >= 60 -> 8_000_000
                bestSize.width >= 1920 -> 5_000_000
                else -> 3_000_000
            }

            val heightLabel = when {
                bestSize.height >= 2160 || bestSize.width >= 3840 -> "4K"
                bestSize.height >= 1440 || bestSize.width >= 2560 -> "1440p"
                bestSize.height >= 1080 || bestSize.width >= 1920 -> "1080p"
                else -> "720p"
            }

            CameraCaptureProfile(
                width = bestSize.width,
                height = bestSize.height,
                fps = finalFps,
                maxBitrateBps = bitrateBps,
                label = "$heightLabel • ${finalFps}fps"
            )
        } catch (_: Exception) {
            defaultProfile
        }
    }
}
