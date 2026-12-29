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
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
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

/**
 * Adaptive media bitrate profiles keyed to the active radio tier so BLE Coded S8,
 * BLE Coded S2, BLE 1M, and Wi-Fi Direct all carry voice & images without exceeding
 * the 32-fragment Selective ACK window or saturating the shared air interface.
 */
enum class RadioBitrateMode(
    val shortLabel: String,
    val voiceDecimate: Int,
    val voiceBytesPerSec: Int,
    val maxVoiceMs: Long,
    val maxImageBytes: Int,
    val maxImageWidth: Int,
    val maxImageHeight: Int,
    val txPacingMs: Long
) {
    BLE_S8_LR(
        shortLabel = "Coded S8",
        voiceDecimate = 5, // 1,600 Hz -> 800 B/s
        voiceBytesPerSec = 800,
        maxVoiceMs = 4_500L, // <= 3,644 B encrypted (25 frags)
        maxImageBytes = 2_200,
        maxImageWidth = 160,
        maxImageHeight = 120,
        txPacingMs = 180L
    ),
    BLE_S2_BALANCED(
        shortLabel = "Coded S2",
        voiceDecimate = 4, // 2,000 Hz -> 1,000 B/s
        voiceBytesPerSec = 1_000,
        maxVoiceMs = 4_500L, // <= 4,544 B encrypted (31 frags)
        maxImageBytes = 3_600,
        maxImageWidth = 200,
        maxImageHeight = 150,
        txPacingMs = 120L
    ),
    BLE_1M(
        shortLabel = "BLE 1M",
        voiceDecimate = 4, // 2,000 Hz -> 1,000 B/s
        voiceBytesPerSec = 1_000,
        maxVoiceMs = 4_500L, // <= 4,544 B encrypted (31 frags)
        maxImageBytes = 3_800,
        maxImageWidth = 200,
        maxImageHeight = 150,
        txPacingMs = 95L
    ),
    WIFI_FAST(
        shortLabel = "Wi-Fi HD",
        voiceDecimate = 2, // 4,000 Hz -> 2,000 B/s
        voiceBytesPerSec = 2_000,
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
        const val MAX_RECORD_MS = 4_500L // Safe <= 31 BLE frags at 1,000 B/s (and 25 frags at 800 B/s)
        const val MAX_RECORD_MS_WIFI = 5_000L
        private const val HEADER_MAGIC: Byte = 0xAD.toByte()
        private const val HEADER_SIZE = 8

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
            for (i in 0 until outLen) {
                val srcPos = i / ratio
                val i0 = srcPos.toInt().coerceIn(0, sampleCount - 1)
                val i1 = (i0 + 1).coerceIn(0, sampleCount - 1)
                val frac = srcPos - i0
                outPcm[i] = (lowRate[i0] * (1f - frac) + lowRate[i1] * frac).toInt().coerceIn(-32768, 32767).toShort()
            }
            return outPcm
        }
    }

    private var audioRecord: AudioRecord? = null
    private var recordJob: Job? = null
    private val pcmBufferList = ArrayList<Short>(CAPTURE_SAMPLE_RATE * 5)
    private val waveformSamples = mutableListOf<Float>()
    private var recordStartMs = 0L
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
        currentDecimateFactor = bitrateMode?.voiceDecimate ?: if (highQualityWifi) DECIMATE_FACTOR_WIFI else DECIMATE_FACTOR
        currentMaxRecordMs = bitrateMode?.maxVoiceMs ?: if (highQualityWifi) MAX_RECORD_MS_WIFI else MAX_RECORD_MS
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

        val factor = currentDecimateFactor
        if (pcmCopy.size < factor * 8) return null
        return CompressedVoiceClip(encodeAdpcm(pcmCopy, factor), elapsed, wf, CAPTURE_SAMPLE_RATE / factor)
    }

    fun togglePlayback(messageId: String, encodedBytes: ByteArray?) {
        if (_playingMessageId.value == messageId) {
            stopPlayback()
            return
        }
        stopPlayback()
        if (encodedBytes == null || encodedBytes.isEmpty()) return
        val pcm8k = decodeAdpcmTo8k(encodedBytes)
        if (pcm8k.isEmpty()) return

        _playingMessageId.value = messageId
        _playbackProgress.value = 0f

        playJob = scope.launch(Dispatchers.IO) {
            runCatching {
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
            }.onFailure { err -> Log.e(TAG, "AudioTrack error: ${err.message}") }.also { stopPlayback() }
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
