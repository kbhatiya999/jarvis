package com.kbhatiya999.jarvis

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import com.kbhatiya999.jarvis.core.JarvisLog
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random

/**
 * 111/1.8 On-device voice converter backed by ONNX Runtime (`contentvec.onnx`, `generator.onnx`, `rvc.json`).
 *
 * The model files are never bundled in the APK: they are pushed into
 * `context.getExternalFilesDir("voice-rvc")` (`/sdcard/Android/data/<pkg>/files/voice-rvc/`).
 * Sessions load lazily on the first conversion and stay cached until [release] is called.
 */
object RvcEngine {
    private const val TAG = "RvcEngine"
    const val MODEL_DIR = "voice-rvc"
    private const val CONTENTVEC_FILE = "contentvec.onnx"
    private const val GENERATOR_FILE = "generator.onnx"
    private const val CONFIG_FILE = "rvc.json"
    private const val CONTENTVEC_RATE = 16000
    private const val RND_CHANNELS = 192
    private const val RND_SCALE = 0.66666
    private const val INTRA_OP_THREADS = 4

    internal data class Config(
        val sampleRate: Int,
        val version: String,
        val f0: Boolean,
        val featureDim: Int,
        val frameRate: Int,
        val hop16k: Int,
        val pitchBins: Int,
        val f0Min: Float,
        val f0Max: Float,
        val spkCount: Int,
    )

    data class Result(val audio: FloatArray, val sampleRate: Int)

    private val lock = Any()
    private var env: OrtEnvironment? = null
    private var contentvec: OrtSession? = null
    private var generator: OrtSession? = null
    private var config: Config? = null
    private var loadedDirPath: String? = null
    private val rng = Random()

    fun modelDir(context: Context): File? = context.applicationContext.getExternalFilesDir(MODEL_DIR)

    fun available(context: Context): Boolean {
        val dir = modelDir(context) ?: return false
        return File(dir, CONTENTVEC_FILE).isFile &&
            File(dir, GENERATOR_FILE).isFile &&
            File(dir, CONFIG_FILE).isFile
    }

    /**
     * Converts a 16-bit PCM WAV file into the Martin James voice. Run on a background thread only.
     * Index retrieval is disabled (index rate 0).
     */
    fun convert(
        context: Context,
        wavFile: File,
        pitchShiftSemitones: Float = 0f,
        normalize: Boolean = true,
    ): Result = synchronized(lock) {
        val startMs = SystemClock.elapsedRealtime()
        ensureLoadedLocked(context)
        val ortEnv = env ?: error("ONNX Runtime environment not ready")
        val cvSession = contentvec ?: error("contentvec session not loaded")
        val genSession = generator ?: error("generator session not loaded")
        val cfg = config ?: error("rvc.json config not loaded")

        val wav = readWavPcm16(wavFile.readBytes())
        val audio16k = resample(wav.samples, wav.sampleRate, CONTENTVEC_RATE)
        require(audio16k.isNotEmpty()) { "Input audio is empty after resampling" }

        // 1) contentvec: source [1, N] (plain floats in [-1, 1]) -> feats [1, T50, featureDim]
        val (feats50, frames50, featDim) = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(audio16k),
            longArrayOf(1L, audio16k.size.toLong()),
        ).use { sourceTensor ->
            cvSession.run(mapOf("source" to sourceTensor)).use { result ->
                val outValue = result.get("feats").orElse(null)
                    ?: error("contentvec output 'feats' missing")
                val outTensor = outValue as? OnnxTensor
                    ?: error("contentvec output 'feats' is not a tensor")
                val shape = outTensor.info.shape
                require(shape.size == 3 && shape[0] == 1L) {
                    "Unexpected contentvec output shape: ${shape.contentToString()}"
                }
                val t50 = shape[1].toInt()
                val dim = shape[2].toInt()
                val fb = outTensor.floatBuffer.duplicate().apply { rewind() }
                val arr = FloatArray(fb.remaining())
                fb.get(arr)
                Triple(arr, t50, dim)
            }
        }
        require(frames50 > 0 && featDim == cfg.featureDim) {
            "Unexpected contentvec dimensions: T50=$frames50, dim=$featDim (expected ${cfg.featureDim})"
        }

        // 2) upsample features x2 along time (50 fps -> 100 fps)
        val feats100 = upsampleFeatures2x(feats50, frames50, featDim)
        val featFrames100 = frames50 * 2

        // 3) YIN pitch tracking at 10 ms hop (160 at 16 kHz)
        val rawF0 = extractF0Yin(
            samples16k = audio16k,
            sampleRate = CONTENTVEC_RATE,
            hop = cfg.hop16k,
            f0Min = cfg.f0Min,
            f0Max = cfg.f0Max,
        )
        val shiftedF0 = applyPitchShift(rawF0, pitchShiftSemitones)

        // 4) match feature and pitch lengths to the shorter sequence
        val t = minOf(featFrames100, shiftedF0.size)
        require(t > 0) { "Aligned sequence length is zero (feats=$featFrames100, f0=${shiftedF0.size})" }
        val phone = if (featFrames100 == t) feats100 else feats100.copyOf(t * featDim)
        val pitchf = if (shiftedF0.size == t) shiftedF0 else shiftedF0.copyOf(t)
        val pitch = f0ToCoarse(pitchf, cfg.f0Min, cfg.f0Max, cfg.pitchBins)
        val rnd = FloatArray(RND_CHANNELS * t) { (rng.nextGaussian() * RND_SCALE).toFloat() }

        // 5) generator: audio [1, 1, N] at cfg.sampleRate
        val rawOut = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(phone), longArrayOf(1L, t.toLong(), featDim.toLong())).use { phoneT ->
            OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(t.toLong())), longArrayOf(1L)).use { lenT ->
                OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(pitch), longArrayOf(1L, t.toLong())).use { pitchT ->
                    OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(pitchf), longArrayOf(1L, t.toLong())).use { pitchfT ->
                        OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1L)).use { dsT ->
                            OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(rnd), longArrayOf(1L, RND_CHANNELS.toLong(), t.toLong())).use { rndT ->
                                val inputs = mapOf(
                                    "phone" to phoneT,
                                    "phone_lengths" to lenT,
                                    "pitch" to pitchT,
                                    "pitchf" to pitchfT,
                                    "ds" to dsT,
                                    "rnd" to rndT,
                                )
                                genSession.run(inputs).use { result ->
                                    val outValue = result.get("audio").orElse(null)
                                        ?: error("generator output 'audio' missing")
                                    val outTensor = outValue as? OnnxTensor
                                        ?: error("generator output 'audio' is not a tensor")
                                    val fb = outTensor.floatBuffer.duplicate().apply { rewind() }
                                    val arr = FloatArray(fb.remaining())
                                    fb.get(arr)
                                    arr
                                }
                            }
                        }
                    }
                }
            }
        }

        val finalAudio = if (normalize) softNormalize(rawOut, targetPeak = 0.9f) else rawOut
        val elapsedMs = SystemClock.elapsedRealtime() - startMs
        JarvisLog.i(TAG, "converted ${audio16k.size} samples (T=$t) to ${finalAudio.size} @ ${cfg.sampleRate} Hz in ${elapsedMs} ms")
        Result(finalAudio, cfg.sampleRate)
    }

    /** Releases cached ONNX sessions to reclaim memory. Safe to call repeatedly. */
    fun release() = synchronized(lock) {
        try { contentvec?.close() } catch (_: Exception) {}
        try { generator?.close() } catch (_: Exception) {}
        contentvec = null
        generator = null
        config = null
        loadedDirPath = null
        JarvisLog.i(TAG, "released voice converter sessions")
    }

    private fun ensureLoadedLocked(context: Context) {
        val dir = modelDir(context) ?: error("External files directory unavailable")
        val cvFile = File(dir, CONTENTVEC_FILE)
        val genFile = File(dir, GENERATOR_FILE)
        val cfgFile = File(dir, CONFIG_FILE)
        require(cvFile.isFile && genFile.isFile && cfgFile.isFile) {
            "Missing voice converter files in ${dir.absolutePath}"
        }
        if (contentvec != null && generator != null && config != null && loadedDirPath == dir.absolutePath) {
            return
        }
        release()
        val parsed = parseConfig(cfgFile.readText())
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        JarvisLog.i(TAG, "loading voice converter models from ${dir.absolutePath} (sampleRate=${parsed.sampleRate})")
        val loadStart = SystemClock.elapsedRealtime()
        OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(INTRA_OP_THREADS)
            val cv = ortEnv.createSession(cvFile.absolutePath, opts)
            val gen = try {
                ortEnv.createSession(genFile.absolutePath, opts)
            } catch (t: Throwable) {
                try { cv.close() } catch (_: Exception) {}
                throw t
            }
            contentvec = cv
            generator = gen
            config = parsed
            loadedDirPath = dir.absolutePath
        }
        JarvisLog.i(TAG, "loaded voice converter sessions in ${SystemClock.elapsedRealtime() - loadStart} ms")
    }

    private fun parseConfig(text: String): Config {
        val json = JSONObject(text)
        val sampleRate = json.optInt("sample_rate", 0)
        require(sampleRate > 0) { "rvc.json missing valid sample_rate" }
        return Config(
            sampleRate = sampleRate,
            version = json.optString("version", "v2"),
            f0 = json.optBoolean("f0", true),
            featureDim = json.optInt("feature_dim", 768),
            frameRate = json.optInt("frame_rate", 100),
            hop16k = json.optInt("hop_16k", 160),
            pitchBins = json.optInt("pitch_bins", 255),
            f0Min = json.optDouble("f0_min", 50.0).toFloat(),
            f0Max = json.optDouble("f0_max", 1100.0).toFloat(),
            spkCount = json.optInt("spk_count", 1),
        )
    }
}
