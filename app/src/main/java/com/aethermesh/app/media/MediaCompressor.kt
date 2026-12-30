package com.aethermesh.app.media

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.util.ErrorLogStore

/**
 * Adaptive media bitrate profiles keyed to the active radio tier so BLE Coded S8,
 * BLE Coded S2, BLE 1M, and Wi-Fi Direct all carry voice & images without exceeding
 * the 32-fragment Selective ACK window or saturating the shared air interface.
 */
enum class RadioBitrateMode(
    val shortLabel: String,
    val voiceDecimate: Int,
    val amrBitrateBps: Int,
    val voiceBytesPerSec: Int,
    val maxVoiceMs: Long,
    val maxImageBytes: Int,
    val maxImageWidth: Int,
    val maxImageHeight: Int,
    val txPacingMs: Long
) {
    BLE_S8_LR(
        shortLabel = "Coded S8",
        voiceDecimate = 5, // ADPCM fallback 1,600 Hz
        amrBitrateBps = 4_750, // AMR-NB 4.75 kbps @ 8,000 Hz (~650 B/s)
        voiceBytesPerSec = 650,
        maxVoiceMs = 4_500L, // <= 2,969 B encrypted (20 frags)
        maxImageBytes = 2_200,
        maxImageWidth = 160,
        maxImageHeight = 120,
        txPacingMs = 180L
    ),
    BLE_S2_BALANCED(
        shortLabel = "Coded S2",
        voiceDecimate = 4, // ADPCM fallback 2,000 Hz
        amrBitrateBps = 6_700, // AMR-NB 6.70 kbps @ 8,000 Hz (~900 B/s)
        voiceBytesPerSec = 900,
        maxVoiceMs = 4_500L, // <= 4,094 B encrypted (28 frags)
        maxImageBytes = 3_600,
        maxImageWidth = 200,
        maxImageHeight = 150,
        txPacingMs = 120L
    ),
    BLE_1M(
        shortLabel = "BLE 1M",
        voiceDecimate = 4,
        amrBitrateBps = 6_700, // AMR-NB 6.70 kbps @ 8,000 Hz (~900 B/s)
        voiceBytesPerSec = 900,
        maxVoiceMs = 4_500L, // <= 4,094 B encrypted (28 frags)
        maxImageBytes = 3_800,
        maxImageWidth = 200,
        maxImageHeight = 150,
        txPacingMs = 95L
    ),
    WIFI_FAST(
        shortLabel = "Wi-Fi HD",
        voiceDecimate = 2, // ADPCM fallback 4,000 Hz
        amrBitrateBps = 12_200, // AMR-NB 12.2 kbps @ 8,000 Hz (~1,600 B/s)
        voiceBytesPerSec = 1_600,
        maxVoiceMs = 5_000L,
        maxImageBytes = 64_000,
        maxImageWidth = 640,
        maxImageHeight = 480,
        txPacingMs = 20L
    );

    fun effectiveImageConfig(userConfig: ImageCompressionConfig): ImageCompressionConfig {
        if (this == WIFI_FAST) return userConfig
        return userConfig.copy(
            maxWidth = userConfig.maxWidth.coerceAtMost(maxImageWidth),
            maxHeight = userConfig.maxHeight.coerceAtMost(maxImageHeight),
            maxBytes = userConfig.safeMaxBytes.coerceAtMost(maxImageBytes)
        )
    }

    companion object {
        fun resolve(
            phyMode: BlePhyMode,
            peerRssi: Int?,
            wifiDirectConnected: Boolean,
            wifiAwareConnected: Boolean = false
        ): RadioBitrateMode = when {
            wifiDirectConnected -> WIFI_FAST
            phyMode == BlePhyMode.LEGACY_1M -> BLE_1M
            wifiAwareConnected -> BLE_S2_BALANCED
            peerRssi != null && peerRssi > -80 -> BLE_S2_BALANCED
            else -> BLE_S8_LR
        }
    }
}

enum class ImagePreset(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBytes: Int,
    val label: String
) {
    ECO(160, 120, 2_400, "160×120"),
    BALANCED(200, 150, 3_500, "200×150"),
    MAX(240, 180, 4_600, "240×180")
}

@Immutable
data class ImageCompressionConfig(
    val useColor: Boolean = false,
    val maxWidth: Int = MediaCompressor.MAX_IMAGE_WIDTH,
    val maxHeight: Int = MediaCompressor.MAX_IMAGE_HEIGHT,
    val maxBytes: Int = MediaCompressor.MAX_IMAGE_BYTES
) {
    val safeMaxBytes: Int
        get() = maxBytes.coerceIn(MediaCompressor.MIN_IMAGE_BYTES, MediaCompressor.MAX_SAFE_MESH_IMAGE_BYTES)

    fun estimatedFragments(): Int {
        // 28B = 12B GCM nonce + 16B GCM auth tag; 150B = FragmentationManager.MAX_FRAGMENT_PAYLOAD_BYTES
        val encryptedBytes = safeMaxBytes + 28
        return ((encryptedBytes + 149) / 150).coerceIn(1, 32)
    }

    fun estimatedBleSeconds(): Float = estimatedFragments() * 0.14f

    companion object {
        fun fromPreset(preset: ImagePreset, useColor: Boolean): ImageCompressionConfig =
            ImageCompressionConfig(
                useColor = useColor,
                maxWidth = preset.maxWidth,
                maxHeight = preset.maxHeight,
                maxBytes = preset.maxBytes
            )
    }
}

/**
 * Extreme media compression engineered for BLE Coded PHY S8:
 * - Images: configurable grayscale or color WEBP_LOSSY (or WEBP < API 30), default 160x120 <= 2,400 bytes,
 *   adjustable up to 240x180 <= 4,600 bytes (safe under 32 x 150B = 4,800B Selective ACK window minus 28B GCM overhead).
 * - Voice: AudioRecord 8,000 Hz mono PCM 16-bit (max 5s) -> subsampled 4-bit IMA ADPCM (~500-1000 B/s)
 *   with linear-interpolated AudioTrack decoder for playback.
 */
object MediaCompressor {
    const val MAX_IMAGE_WIDTH = 160
    const val MAX_IMAGE_HEIGHT = 120
    const val MIN_IMAGE_BYTES = 1_200
    const val MAX_IMAGE_BYTES = 2_400
    const val MAX_SAFE_MESH_IMAGE_BYTES = 4_600

    fun compressImageForMesh(
        bitmap: Bitmap,
        config: ImageCompressionConfig = ImageCompressionConfig()
    ): ByteArray {
        val targetBytes = config.safeMaxBytes
        val ratio = min(
            config.maxWidth.toFloat() / bitmap.width.coerceAtLeast(1),
            config.maxHeight.toFloat() / bitmap.height.coerceAtLeast(1)
        ).coerceAtMost(1.0f)

        var targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(16)
        var targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(16)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        var working: Bitmap = if (config.useColor) {
            if (scaled === bitmap) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                scaled
            }
        } else {
            val gray = toHighContrastGrayscale(scaled)
            if (scaled !== bitmap) scaled.recycle()
            gray
        }

        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        val out = ByteArrayOutputStream()
        var quality = if (config.useColor) 78 else 72
        var result: ByteArray

        while (true) {
            out.reset()
            working.compress(format, quality, out)
            result = out.toByteArray()
            if (result.size <= targetBytes || quality <= 8) break
            quality -= 6
        }

        while (result.size > targetBytes && targetW > 48 && targetH > 36) {
            targetW = (targetW * 0.85f).roundToInt().coerceAtLeast(48)
            targetH = (targetH * 0.85f).roundToInt().coerceAtLeast(36)
            val smaller = Bitmap.createScaledBitmap(working, targetW, targetH, true)
            working.recycle()
            working = smaller
            out.reset()
            working.compress(format, 18, out)
            result = out.toByteArray()
        }

        working.recycle()
        return result
    }

    /**
     * High-resolution compression used exclusively over direct Wi-Fi Direct TCP links
     * (bypasses the 32-fragment BLE limit while staying ECDH-encrypted).
     */
    fun compressImageForWifiDirect(
        bitmap: Bitmap,
        useColor: Boolean = true,
        maxWidth: Int = 640,
        maxHeight: Int = 480,
        maxBytes: Int = 64_000
    ): ByteArray {
        val ratio = min(
            maxWidth.toFloat() / bitmap.width.coerceAtLeast(1),
            maxHeight.toFloat() / bitmap.height.coerceAtLeast(1)
        ).coerceAtMost(1.0f)

        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(32)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(32)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val working = if (useColor) {
            if (scaled === bitmap) bitmap.copy(Bitmap.Config.ARGB_8888, false) else scaled
        } else {
            val gray = toHighContrastGrayscale(scaled)
            if (scaled !== bitmap) scaled.recycle()
            gray
        }

        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        val out = ByteArrayOutputStream()
        var quality = 86
        var result: ByteArray
        while (true) {
            out.reset()
            working.compress(format, quality, out)
            result = out.toByteArray()
            if (result.size <= maxBytes || quality <= 22) break
            quality -= 8
        }
        working.recycle()
        return result
    }

    fun decodeCompressedImage(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
    }

    private fun toHighContrastGrayscale(src: Bitmap): Bitmap {
        val result = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        val contrast = 1.45f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val grayMatrix = ColorMatrix().apply { setSaturation(0f) }
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayMatrix.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(grayMatrix)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return result
    }
}

data class CompressedVoiceClip(
    val encodedBytes: ByteArray,
    val durationMs: Long,
    val waveform: List<Float>,
    val sampleRateEncoded: Int
)

class AudioVoiceCodec(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "AudioVoiceCodec"
        const val CAPTURE_SAMPLE_RATE = 8_000
        const val DECIMATE_FACTOR_S8 = 5 // 8000 / 5 = 1600 Hz -> 4-bit ADPCM = 800 B/s (safe on Coded S8)
        const val DECIMATE_FACTOR = 4 // 8000 / 4 = 2000 Hz -> 4-bit ADPCM = 1 KB/s (S2 / 1M)
        const val DECIMATE_FACTOR_WIFI = 2 // 8000 / 2 = 4000 Hz -> 2 KB/s for fast Wi-Fi Direct links
        const val ENCODED_SAMPLE_RATE = CAPTURE_SAMPLE_RATE / DECIMATE_FACTOR
        const val MAX_RECORD_MS = 4_500L // Safe <= 28 BLE frags even at 6.7 kbps AMR-NB
        const val MAX_RECORD_MS_WIFI = 5_000L
        private const val HEADER_MAGIC: Byte = 0xAD.toByte()
        const val HEADER_MAGIC_AMR: Byte = 0xAE.toByte()
        private const val HEADER_SIZE = 8
        private const val AMR_FRAME_SAMPLES = 160 // 20 ms at 8,000 Hz

        // 3GPP TS 26.101 IF1 AMR-NB frame total byte sizes indexed by 4-bit FT (0..15)
        private val AMR_IF1_FRAME_BYTES = intArrayOf(
            13, 14, 16, 18, 20, 21, 27, 32,
            6, 1, 1, 1, 1, 1, 1, 1
        )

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

        fun encodeAdpcm(pcm8k: ShortArray, decimateFactor: Int = DECIMATE_FACTOR): ByteArray {
            val factor = decimateFactor.coerceIn(1, 8)
            val encodedRate = CAPTURE_SAMPLE_RATE / factor
            val downLen = pcm8k.size / factor
            if (downLen <= 0) return ByteArray(0)
            val downsampled = ShortArray(downLen)
            for (i in 0 until downLen) {
                var sum = 0
                val base = i * factor
                for (k in 0 until factor) {
                    sum += pcm8k[base + k].toInt()
                }
                downsampled[i] = (sum / factor).toShort()
            }

            val packedLen = (downLen + 1) / 2
            val buf = ByteBuffer.allocate(HEADER_SIZE + packedLen).order(ByteOrder.BIG_ENDIAN)
            buf.put(HEADER_MAGIC)
            buf.putShort(encodedRate.toShort())
            buf.putInt(downLen)
            buf.put(0)

            var predictor = 0
            var stepIndex = 0
            var currentByte = 0
            for (i in 0 until downLen) {
                val sample = downsampled[i].toInt()
                val step = STEP_TABLE[stepIndex]
                var diff = sample - predictor
                var code = 0
                if (diff < 0) {
                    code = 8
                    diff = -diff
                }
                var tempStep = step
                if (diff >= tempStep) {
                    code = code or 4
                    diff -= tempStep
                }
                tempStep = tempStep shr 1
                if (diff >= tempStep) {
                    code = code or 2
                    diff -= tempStep
                }
                tempStep = tempStep shr 1
                if (diff >= tempStep) {
                    code = code or 1
                }

                var diffQ = step shr 3
                if ((code and 4) != 0) diffQ += step
                if ((code and 2) != 0) diffQ += (step shr 1)
                if ((code and 1) != 0) diffQ += (step shr 2)
                predictor = if ((code and 8) != 0) predictor - diffQ else predictor + diffQ
                predictor = predictor.coerceIn(-32768, 32767)
                stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, STEP_TABLE.lastIndex)

                if ((i and 1) == 0) {
                    currentByte = (code and 0x0F) shl 4
                } else {
                    currentByte = currentByte or (code and 0x0F)
                    buf.put(currentByte.toByte())
                }
            }
            if ((downLen and 1) != 0) buf.put(currentByte.toByte())
            return buf.array()
        }

        fun decodeAdpcmTo8k(encoded: ByteArray): ShortArray {
            if (encoded.size <= HEADER_SIZE || encoded[0] != HEADER_MAGIC) return ShortArray(0)
            val buf = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
            buf.get()
            val encodedRate = buf.short.toInt() and 0xFFFF
            val sampleCount = buf.int
            buf.get()
            if (sampleCount <= 0 || encodedRate <= 0) return ShortArray(0)

            val lowRate = ShortArray(sampleCount)
            var predictor = 0
            var stepIndex = 0
            var byteIndex = HEADER_SIZE

            for (i in 0 until sampleCount) {
                val packed = encoded.getOrNull(byteIndex)?.toInt()?.and(0xFF) ?: 0
                val code = if ((i and 1) == 0) {
                    (packed ushr 4) and 0x0F
                } else {
                    byteIndex++
                    packed and 0x0F
                }

                val step = STEP_TABLE[stepIndex]
                var diffQ = step shr 3
                if ((code and 4) != 0) diffQ += step
                if ((code and 2) != 0) diffQ += (step shr 1)
                if ((code and 1) != 0) diffQ += (step shr 2)
                predictor = if ((code and 8) != 0) predictor - diffQ else predictor + diffQ
                predictor = predictor.coerceIn(-32768, 32767)
                stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, STEP_TABLE.lastIndex)
                lowRate[i] = predictor.toShort()
            }

            val ratio = (CAPTURE_SAMPLE_RATE.toFloat() / encodedRate.toFloat()).coerceAtLeast(1f)
            val outLen = (sampleCount * ratio).toInt().coerceAtMost(CAPTURE_SAMPLE_RATE * 6)
            val outPcm = ShortArray(outLen)
            var lp = 0f
            for (i in 0 until outLen) {
                val srcPos = i / ratio
                val i0 = srcPos.toInt().coerceIn(0, sampleCount - 1)
                val i1 = (i0 + 1).coerceIn(0, sampleCount - 1)
                val frac = srcPos - i0
                val interp = lowRate[i0] * (1f - frac) + lowRate[i1] * frac
                lp = lp * 0.28f + interp * 0.72f
                outPcm[i] = lp.toInt().coerceIn(-32768, 32767).toShort()
            }
            return outPcm
        }

        /**
         * Strips low-frequency rumble (<100 Hz) and softly normalizes quiet speech
         * before encoding so ultra-low-bitrate codecs preserve maximum vocal clarity.
         */
        fun conditionSpeechPcm(pcm8k: ShortArray): ShortArray {
            if (pcm8k.isEmpty()) return pcm8k
            val filtered = FloatArray(pcm8k.size)
            var prevX = 0f
            var prevY = 0f
            var peak = 1f
            for (i in pcm8k.indices) {
                val x = pcm8k[i].toFloat()
                val y = x - prevX + 0.94f * prevY
                prevX = x
                prevY = y
                filtered[i] = y
                val a = abs(y)
                if (a > peak) peak = a
            }
            val gain = if (peak > 450f) (22_000f / peak).coerceIn(0.8f, 4.0f) else 1.0f
            return ShortArray(pcm8k.size) { i ->
                (filtered[i] * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        fun amrIf1FrameSize(headerByte: Byte): Int {
            val ft = (headerByte.toInt() ushr 3) and 0x0F
            return AMR_IF1_FRAME_BYTES[ft]
        }

        /**
         * Encodes 8 kHz PCM using native Android MediaCodec AMR-NB (audio/3gpp, 4.75–12.2 kbps @ 8 kHz).
         * Falls back automatically to ADPCM (0xAD) if the runtime lacks an AMR-NB encoder.
         */
        fun encodeVoice(pcm8k: ShortArray, mode: RadioBitrateMode): ByteArray {
            if (pcm8k.isEmpty()) return ByteArray(0)
            val conditioned = conditionSpeechPcm(pcm8k)
            val amrBytes = runCatching { encodeAmrNb(conditioned, mode.amrBitrateBps, mode.ordinal) }.getOrNull()
            if (amrBytes != null && amrBytes.size > HEADER_SIZE) {
                return amrBytes
            }
            return encodeAdpcm(conditioned, mode.voiceDecimate)
        }

        fun decodeVoiceTo8k(encoded: ByteArray): ShortArray {
            if (encoded.size <= HEADER_SIZE) return ShortArray(0)
            return when (encoded[0]) {
                HEADER_MAGIC_AMR -> runCatching { decodeAmrNbTo8k(encoded) }.getOrDefault(ShortArray(0))
                HEADER_MAGIC -> decodeAdpcmTo8k(encoded)
                else -> ShortArray(0)
            }
        }

        private fun encodeAmrNb(pcm8k: ShortArray, bitrateBps: Int, modeOrdinal: Int): ByteArray? {
            val paddedLen = ((pcm8k.size + AMR_FRAME_SAMPLES - 1) / AMR_FRAME_SAMPLES) * AMR_FRAME_SAMPLES
            val padded = if (paddedLen == pcm8k.size) pcm8k else pcm8k.copyOf(paddedLen)

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
            val outStream = ByteArrayOutputStream(padded.size / 6)
            try {
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, CAPTURE_SAMPLE_RATE, 1).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AMR_FRAME_SAMPLES * 4)
                }
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()

                val info = MediaCodec.BufferInfo()
                var sampleOffset = 0
                var eosSent = false
                var sawEos = false
                var spins = 0

                while (!sawEos && spins < 500) {
                    spins++
                    if (!eosSent) {
                        val inIdx = codec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            if (sampleOffset >= padded.size) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosSent = true
                            } else {
                                val maxShorts = (inBuf.remaining() / 2).coerceAtMost(padded.size - sampleOffset)
                                val chunkBytes = maxShorts * 2
                                inBuf.order(ByteOrder.LITTLE_ENDIAN)
                                for (i in 0 until maxShorts) {
                                    inBuf.putShort(padded[sampleOffset + i])
                                }
                                val ptsUs = (sampleOffset * 1_000_000L) / CAPTURE_SAMPLE_RATE
                                sampleOffset += maxShorts
                                val flags = if (sampleOffset >= padded.size) {
                                    eosSent = true
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                } else 0
                                codec.queueInputBuffer(inIdx, 0, chunkBytes, ptsUs, flags)
                            }
                        }
                    }

                    var outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                    while (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val tmp = ByteArray(info.size)
                            outBuf.get(tmp)
                            outStream.write(tmp)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawEos = true
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (sawEos) break
                        outIdx = codec.dequeueOutputBuffer(info, 0L)
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val rawFrames = outStream.toByteArray()
            if (rawFrames.isEmpty()) return null

            return ByteBuffer.allocate(HEADER_SIZE + rawFrames.size).order(ByteOrder.BIG_ENDIAN)
                .put(HEADER_MAGIC_AMR)
                .putShort(CAPTURE_SAMPLE_RATE.toShort())
                .putInt(pcm8k.size)
                .put(modeOrdinal.toByte())
                .put(rawFrames)
                .array()
        }

        private fun decodeAmrNbTo8k(encoded: ByteArray): ShortArray {
            if (encoded.size <= HEADER_SIZE || encoded[0] != HEADER_MAGIC_AMR) return ShortArray(0)
            val buf = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
            buf.get()
            val sampleRate = buf.short.toInt() and 0xFFFF
            val expectedSamples = buf.int.coerceIn(0, CAPTURE_SAMPLE_RATE * 10)
            buf.get()
            val stream = ByteArray(encoded.size - HEADER_SIZE)
            buf.get(stream)
            if (stream.isEmpty() || expectedSamples <= 0) return ShortArray(0)

            // Split concatenated AMR-NB IF1 frames accurately using the 4-bit FT field
            val frames = mutableListOf<ByteArray>()
            var pos = 0
            while (pos < stream.size) {
                val frameLen = amrIf1FrameSize(stream[pos])
                if (frameLen <= 0 || pos + frameLen > stream.size) break
                frames.add(stream.copyOfRange(pos, pos + frameLen))
                pos += frameLen
            }
            if (frames.isEmpty()) return ShortArray(0)

            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
            val pcmBytes = ByteArrayOutputStream(expectedSamples * 2)
            try {
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, sampleRate.coerceAtLeast(CAPTURE_SAMPLE_RATE), 1).apply {
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64)
                }
                codec.configure(format, null, null, 0)
                codec.start()

                val info = MediaCodec.BufferInfo()
                var frameIdx = 0
                var eosSent = false
                var sawEos = false
                var spins = 0

                while (!sawEos && spins < 600) {
                    spins++
                    if (!eosSent) {
                        val inIdx = codec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            if (frameIdx >= frames.size) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosSent = true
                            } else {
                                val f = frames[frameIdx]
                                inBuf.put(f)
                                val ptsUs = frameIdx * 20_000L
                                frameIdx++
                                val flags = if (frameIdx >= frames.size) {
                                    eosSent = true
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                } else 0
                                codec.queueInputBuffer(inIdx, 0, f.size, ptsUs, flags)
                            }
                        }
                    }

                    var outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                    while (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val tmp = ByteArray(info.size)
                            outBuf.get(tmp)
                            pcmBytes.write(tmp)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawEos = true
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (sawEos) break
                        outIdx = codec.dequeueOutputBuffer(info, 0L)
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val rawPcm = pcmBytes.toByteArray()
            val totalShorts = (rawPcm.size / 2).coerceAtMost(expectedSamples)
            if (totalShorts <= 0) return ShortArray(0)
            val bb = ByteBuffer.wrap(rawPcm).order(ByteOrder.LITTLE_ENDIAN)
            return ShortArray(totalShorts) { bb.short }
        }
    }

    private var audioRecord: AudioRecord? = null
    private var recordJob: Job? = null
    private val pcmBufferList = ArrayList<Short>(CAPTURE_SAMPLE_RATE * 5)
    private val waveformSamples = mutableListOf<Float>()
    private var recordStartMs = 0L
    private var currentBitrateMode = RadioBitrateMode.BLE_S8_LR
    private var currentDecimateFactor = DECIMATE_FACTOR
    private var currentMaxRecordMs = MAX_RECORD_MS

    private var playJob: Job? = null
    private var audioTrack: AudioTrack? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _liveAmplitude = MutableStateFlow(0f)
    val liveAmplitude: StateFlow<Float> = _liveAmplitude.asStateFlow()

    private val _recordingElapsedMs = MutableStateFlow(0L)
    val recordingElapsedMs: StateFlow<Long> = _recordingElapsedMs.asStateFlow()

    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        highQualityWifi: Boolean = false,
        bitrateMode: RadioBitrateMode? = null,
        onMaxDurationReached: ((CompressedVoiceClip) -> Unit)? = null
    ): Boolean {
        if (_isRecording.value || !hasRecordPermission()) return false
        val resolvedMode = bitrateMode ?: if (highQualityWifi) RadioBitrateMode.WIFI_FAST else RadioBitrateMode.BLE_S2_BALANCED
        currentBitrateMode = resolvedMode
        currentDecimateFactor = resolvedMode.voiceDecimate
        currentMaxRecordMs = resolvedMode.maxVoiceMs
        val activeMaxMs = currentMaxRecordMs
        return runCatching {
            stopPlayback()
            val minBuf = AudioRecord.getMinBufferSize(CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(1600)
            val ar = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
            if (ar.state != AudioRecord.STATE_INITIALIZED) {
                ar.release()
                return false
            }

            synchronized(pcmBufferList) { pcmBufferList.clear() }
            waveformSamples.clear()
            recordStartMs = System.currentTimeMillis()
            _recordingElapsedMs.value = 0L
            _isRecording.value = true
            audioRecord = ar
            ar.startRecording()

            recordJob = scope.launch(Dispatchers.IO) {
                val readBuf = ShortArray(400)
                val maxSamples = ((CAPTURE_SAMPLE_RATE * activeMaxMs) / 1000L).toInt()
                while (isActive && _isRecording.value) {
                    val read = ar.read(readBuf, 0, readBuf.size)
                    if (read > 0) {
                        var peak = 0
                        synchronized(pcmBufferList) {
                            for (i in 0 until read) {
                                if (pcmBufferList.size < maxSamples) {
                                    val s = readBuf[i]
                                    pcmBufferList.add(s)
                                    val a = abs(s.toInt())
                                    if (a > peak) peak = a
                                }
                            }
                        }
                        val normAmp = (peak / 20_000f).coerceIn(0.08f, 1.0f)
                        _liveAmplitude.value = normAmp
                        waveformSamples.add(normAmp)
                        val elapsed = (System.currentTimeMillis() - recordStartMs).coerceAtMost(activeMaxMs)
                        _recordingElapsedMs.value = elapsed
                        if (elapsed >= activeMaxMs) {
                            val clip = stopRecording()
                            if (clip != null) onMaxDurationReached?.invoke(clip)
                            break
                        }
                    } else {
                        delay(15L)
                    }
                }
            }
            true
        }.getOrElse { err ->
            Log.e(TAG, "AudioRecord start failed: ${err.message}")
            ErrorLogStore.recordError(TAG, "AudioRecord start failed", err)
            cleanupRecorder()
            false
        }
    }

    fun stopRecording(): CompressedVoiceClip? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        val elapsed = (System.currentTimeMillis() - recordStartMs).coerceIn(250L, currentMaxRecordMs)
        recordJob?.cancel()
        recordJob = null
        cleanupRecorder()

        val pcmCopy = synchronized(pcmBufferList) {
            ShortArray(pcmBufferList.size) { pcmBufferList[it] }.also { pcmBufferList.clear() }
        }
        val wf = downsampleWaveform(waveformSamples, 20)
        _liveAmplitude.value = 0f
        _recordingElapsedMs.value = 0L

        val mode = currentBitrateMode
        if (pcmCopy.size < mode.voiceDecimate * 8) return null
        val encoded = encodeVoice(pcmCopy, mode)
        val encodedRate = if (encoded.isNotEmpty() && encoded[0] == HEADER_MAGIC_AMR) {
            CAPTURE_SAMPLE_RATE
        } else {
            CAPTURE_SAMPLE_RATE / mode.voiceDecimate
        }
        return CompressedVoiceClip(encoded, elapsed, wf, encodedRate)
    }

    fun togglePlayback(messageId: String, encodedBytes: ByteArray?) {
        if (_playingMessageId.value == messageId) {
            stopPlayback()
            return
        }
        stopPlayback()
        if (encodedBytes == null || encodedBytes.isEmpty()) return

        _playingMessageId.value = messageId
        _playbackProgress.value = 0f

        playJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val pcm8k = decodeVoiceTo8k(encodedBytes)
                if (pcm8k.isEmpty()) return@launch
                val minBuf = AudioTrack.getMinBufferSize(CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(pcm8k.size * 2)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(CAPTURE_SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                audioTrack = track
                track.write(pcm8k, 0, pcm8k.size)
                track.play()

                val durationMs = ((pcm8k.size * 1000L) / CAPTURE_SAMPLE_RATE).coerceAtLeast(250L)
                val start = System.currentTimeMillis()
                while (isActive && _playingMessageId.value == messageId) {
                    val elapsed = System.currentTimeMillis() - start
                    _playbackProgress.value = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= durationMs + 60L) break
                    delay(50L)
                }
            }.onFailure { err ->
                Log.e(TAG, "AudioTrack error: ${err.message}")
                ErrorLogStore.recordError(TAG, "AudioTrack playback failed", err)
            }.also { stopPlayback() }
        }
    }

    fun stopPlayback() {
        playJob?.cancel()
        playJob = null
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
        _playingMessageId.value = null
        _playbackProgress.value = 0f
    }

    private fun cleanupRecorder() {
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun downsampleWaveform(samples: List<Float>, targetBars: Int): List<Float> {
        if (samples.isEmpty()) return List(targetBars) { 0.25f }
        if (samples.size <= targetBars) return samples
        val step = samples.size.toFloat() / targetBars.toFloat()
        return List(targetBars) { i -> samples[(i * step).toInt().coerceIn(0, samples.lastIndex)] }
    }

    fun release() {
        recordJob?.cancel()
        cleanupRecorder()
        stopPlayback()
    }
}
