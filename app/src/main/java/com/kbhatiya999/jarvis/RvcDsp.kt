package com.kbhatiya999.jarvis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 111/1.8 Pure DSP helpers for the on-device voice converter: WAV reading, windowed-sinc resampling,
 * 2x linear feature upsampling, YIN f0 tracking, coarse mel pitch quantization, peak normalization,
 * PCM16 conversion, and sentence splitting.
 */
internal data class WavData(val samples: FloatArray, val sampleRate: Int)

internal fun readWavPcm16(bytes: ByteArray): WavData {
    require(bytes.size >= 44) { "WAV too short (${bytes.size} bytes)" }
    require(ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE") { "Not a RIFF/WAVE file" }

    var audioFormat = -1
    var channels = -1
    var sampleRate = -1
    var bitsPerSample = -1
    var dataOffset = -1
    var dataSize = 0

    var offset = 12
    while (offset + 8 <= bytes.size) {
        val id = ascii(bytes, offset, 4)
        val rawSize = readU32LE(bytes, offset + 4)
        val payloadStart = offset + 8
        val remaining = (bytes.size - payloadStart).toLong()
        val chunkSize = min(rawSize, remaining).coerceAtLeast(0L).toInt()

        when (id) {
            "fmt " -> {
                require(chunkSize >= 16) { "WAV fmt chunk too short ($chunkSize bytes)" }
                audioFormat = readU16LE(bytes, payloadStart)
                channels = readU16LE(bytes, payloadStart + 2)
                sampleRate = readU32LE(bytes, payloadStart + 4).toInt()
                bitsPerSample = readU16LE(bytes, payloadStart + 14)
            }
            "data" -> {
                dataOffset = payloadStart
                dataSize = chunkSize
            }
        }
        if (rawSize > remaining) break
        val padded = rawSize + (rawSize and 1L)
        if (payloadStart.toLong() + padded > bytes.size.toLong()) break
        offset = payloadStart + padded.toInt()
    }

    require(audioFormat == 1) { "Unsupported WAV format ($audioFormat); expected PCM (1)" }
    require(bitsPerSample == 16) { "Unsupported WAV bit depth ($bitsPerSample); expected 16-bit PCM" }
    require(channels >= 1) { "Invalid WAV channel count ($channels)" }
    require(sampleRate > 0) { "Invalid WAV sample rate ($sampleRate)" }
    require(dataOffset >= 0 && dataSize >= channels * 2) { "WAV has no PCM audio data" }

    val bytesPerFrame = channels * 2
    val frameCount = dataSize / bytesPerFrame
    val out = FloatArray(frameCount)
    val invScale = 1f / 32768f
    val invChannels = 1f / channels.toFloat()

    var pos = dataOffset
    for (i in 0 until frameCount) {
        var sum = 0
        for (c in 0 until channels) {
            sum += readI16LE(bytes, pos)
            pos += 2
        }
        out[i] = (sum * invChannels * invScale).coerceIn(-1f, 1f)
    }
    return WavData(out, sampleRate)
}

internal fun resample(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
    require(srcRate > 0 && dstRate > 0) { "Sample rates must be positive ($srcRate -> $dstRate)" }
    if (input.isEmpty() || srcRate == dstRate) return input.copyOf()

    val ratio = dstRate.toDouble() / srcRate.toDouble()
    val outLen = max(1, (input.size * ratio).roundToInt())
    val out = FloatArray(outLen)
    val cutoff = min(1.0, ratio)
    val halfWidth = 8.0
    val radius = min(32.0, halfWidth / cutoff)

    for (i in 0 until outLen) {
        val srcPos = i / ratio
        val left = max(0, floor(srcPos - radius).toInt())
        val right = min(input.size - 1, ceil(srcPos + radius).toInt())
        var acc = 0.0
        var wSum = 0.0
        for (j in left..right) {
            val x = srcPos - j
            val winArg = x / radius
            if (abs(winArg) >= 1.0) continue
            val u = x * cutoff
            val sinc = if (abs(u) < 1e-8) 1.0 else sin(PI * u) / (PI * u)
            val window = 0.5 * (1.0 + cos(PI * winArg))
            val w = sinc * window * cutoff
            acc += input[j] * w
            wSum += w
        }
        out[i] = if (wSum > 1e-8) (acc / wSum).toFloat() else 0f
    }
    return out
}

/**
 * Upsamples row-major `[frames50, dim]` features by 2x along time using linear interpolation
 * matching `F.interpolate(..., scale_factor=2, mode="linear", align_corners=False)`.
 */
internal fun upsampleFeatures2x(feats50: FloatArray, frames50: Int, dim: Int): FloatArray {
    if (frames50 <= 0 || dim <= 0) return FloatArray(0)
    val outFrames = frames50 * 2
    val out = FloatArray(outFrames * dim)
    if (frames50 == 1) {
        System.arraycopy(feats50, 0, out, 0, dim)
        System.arraycopy(feats50, 0, out, dim, dim)
        return out
    }
    val maxIdx = (frames50 - 1).toDouble()
    for (j in 0 until outFrames) {
        val src = ((j + 0.5) * 0.5 - 0.5).coerceIn(0.0, maxIdx)
        val i0 = floor(src).toInt()
        val i1 = min(frames50 - 1, i0 + 1)
        val frac = (src - i0).toFloat()
        val oneMinus = 1f - frac
        val base0 = i0 * dim
        val base1 = i1 * dim
        val outBase = j * dim
        for (d in 0 until dim) {
            out[outBase + d] = feats50[base0 + d] * oneMinus + feats50[base1 + d] * frac
        }
    }
    return out
}

/**
 * YIN / cumulative-mean-normalized-difference pitch tracker at 10 ms hop (160 samples at 16 kHz).
 * Returns f0 in Hz (0f for unvoiced), median-smoothed across 3 frames.
 */
internal fun extractF0Yin(
    samples16k: FloatArray,
    sampleRate: Int = 16000,
    hop: Int = 160,
    f0Min: Float = 50f,
    f0Max: Float = 1100f,
    threshold: Float = 0.15f,
): FloatArray {
    if (samples16k.isEmpty() || hop <= 0 || f0Min <= 0f || f0Max <= f0Min) return FloatArray(0)

    val tauMin = max(2, floor(sampleRate.toDouble() / f0Max).toInt())
    val tauMax = min(512, ceil(sampleRate.toDouble() / f0Min).toInt())
    if (tauMax <= tauMin) return FloatArray(0)

    val winLen = max(tauMax, 320)
    val nFrames = max(1, samples16k.size / hop)
    val padLeft = winLen / 2
    val padRight = winLen / 2 + tauMax + 2
    val padded = FloatArray(padLeft + samples16k.size + padRight)
    System.arraycopy(samples16k, 0, padded, padLeft, samples16k.size)

    val diff = FloatArray(tauMax + 1)
    val cmnd = FloatArray(tauMax + 1)
    val raw = FloatArray(nFrames)

    for (frame in 0 until nFrames) {
        val base = frame * hop // centered on sample frame * hop in padded array
        var energy = 0f
        for (j in 0 until winLen) {
            val s = padded[base + j]
            energy += s * s
        }
        val rms = sqrt(energy / winLen)
        if (rms < 1e-4f) {
            raw[frame] = 0f
            continue
        }

        diff[0] = 0f
        cmnd[0] = 1f
        var runningSum = 0f
        for (tau in 1..tauMax) {
            var sum = 0f
            for (j in 0 until winLen) {
                val d = padded[base + j] - padded[base + j + tau]
                sum += d * d
            }
            diff[tau] = sum
            runningSum += sum
            cmnd[tau] = if (runningSum > 1e-12f) sum * tau / runningSum else 1f
        }

        var bestTau = -1
        var tau = tauMin
        while (tau <= tauMax) {
            if (cmnd[tau] < threshold) {
                while (tau + 1 <= tauMax && cmnd[tau + 1] < cmnd[tau]) tau++
                bestTau = tau
                break
            }
            tau++
        }

        if (bestTau < 0) {
            raw[frame] = 0f
            continue
        }

        val refinedTau = if (bestTau in 2 until tauMax) {
            val s0 = cmnd[bestTau - 1]
            val s1 = cmnd[bestTau]
            val s2 = cmnd[bestTau + 1]
            val denom = 2f * (2f * s1 - s2 - s0)
            if (abs(denom) > 1e-6f) {
                (bestTau + (s2 - s0) / denom).coerceIn(bestTau - 1f, bestTau + 1f)
            } else {
                bestTau.toFloat()
            }
        } else {
            bestTau.toFloat()
        }

        val f0 = if (refinedTau > 0f) sampleRate.toFloat() / refinedTau else 0f
        raw[frame] = if (f0 in f0Min..f0Max) f0 else 0f
    }

    return medianSmooth3(raw)
}

private fun medianSmooth3(values: FloatArray): FloatArray {
    if (values.size < 3) return values.copyOf()
    val out = FloatArray(values.size)
    out[0] = values[0]
    for (i in 1 until values.size - 1) {
        out[i] = median3(values[i - 1], values[i], values[i + 1])
    }
    out[values.size - 1] = values[values.size - 1]
    return out
}

private fun median3(a: Float, b: Float, c: Float): Float = when {
    (a <= b && b <= c) || (c <= b && b <= a) -> b
    (b <= a && a <= c) || (c <= a && a <= b) -> a
    else -> c
}

internal fun applyPitchShift(f0: FloatArray, semitones: Float): FloatArray {
    if (semitones == 0f) return f0.copyOf()
    val factor = 2.0.pow(semitones.toDouble() / 12.0).toFloat()
    return FloatArray(f0.size) { i -> if (f0[i] > 0f) f0[i] * factor else 0f }
}

/**
 * Converts continuous f0 (Hz, 0 for unvoiced) to coarse mel pitch bins in `1..pitchBins`.
 * Unvoiced frames map to bin `1`.
 */
internal fun f0ToCoarse(
    f0: FloatArray,
    f0Min: Float = 50f,
    f0Max: Float = 1100f,
    pitchBins: Int = 255,
): LongArray {
    val maxBin = pitchBins.toLong().coerceAtLeast(2L)
    val f0MelMin = 1127.0 * ln(1.0 + f0Min / 700.0)
    val f0MelMax = 1127.0 * ln(1.0 + f0Max / 700.0)
    val span = f0MelMax - f0MelMin
    val out = LongArray(f0.size)
    for (i in f0.indices) {
        val v = f0[i]
        if (v > 0f && span > 0.0) {
            val f0Mel = 1127.0 * ln(1.0 + v / 700.0)
            out[i] = if (f0Mel > 0.0) {
                ((f0Mel - f0MelMin) * (maxBin - 1) / span + 1.0).roundToLong().coerceIn(1L, maxBin)
            } else {
                1L
            }
        } else {
            out[i] = 1L
        }
    }
    return out
}

internal fun softNormalize(samples: FloatArray, targetPeak: Float = 0.9f, maxGain: Float = 4f): FloatArray {
    if (samples.isEmpty()) return samples
    var peak = 0f
    for (s in samples) {
        val a = abs(s)
        if (a > peak) peak = a
    }
    if (peak < 1e-6f) return samples.copyOf()
    val gain = min(maxGain, targetPeak / peak)
    return FloatArray(samples.size) { i -> (samples[i] * gain).coerceIn(-1f, 1f) }
}

internal fun floatToPcm16(samples: FloatArray): ShortArray = ShortArray(samples.size) { i ->
    (samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
}

/** Splits text into sentences of at most about [maxChars] characters for sequential playback. */
internal fun splitIntoSentences(text: String, maxChars: Int = 200): List<String> {
    val cleaned = text.trim().replace(Regex("\\s+"), " ")
    if (cleaned.isEmpty()) return emptyList()
    if (cleaned.length <= maxChars) return listOf(cleaned)

    val raw = cleaned.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    val out = ArrayList<String>()
    val buf = StringBuilder()

    fun flush() {
        if (buf.isNotEmpty()) {
            out += buf.toString()
            buf.clear()
        }
    }

    for (sentence in raw) {
        if (sentence.length <= maxChars) {
            if (buf.isEmpty()) {
                buf.append(sentence)
            } else if (buf.length + 1 + sentence.length <= maxChars) {
                buf.append(' ').append(sentence)
            } else {
                flush()
                buf.append(sentence)
            }
        } else {
            flush()
            val words = sentence.split(' ')
            for (word in words) {
                if (word.isEmpty()) continue
                if (buf.isEmpty()) {
                    if (word.length <= maxChars) {
                        buf.append(word)
                    } else {
                        var start = 0
                        while (start < word.length) {
                            val end = min(word.length, start + maxChars)
                            out += word.substring(start, end)
                            start = end
                        }
                    }
                } else if (buf.length + 1 + word.length <= maxChars) {
                    buf.append(' ').append(word)
                } else {
                    flush()
                    if (word.length <= maxChars) {
                        buf.append(word)
                    } else {
                        var start = 0
                        while (start < word.length) {
                            val end = min(word.length, start + maxChars)
                            out += word.substring(start, end)
                            start = end
                        }
                    }
                }
            }
            flush()
        }
    }
    flush()
    return out
}

private fun ascii(bytes: ByteArray, offset: Int, len: Int): String =
    String(bytes, offset, len, Charsets.US_ASCII)

private fun readU16LE(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

private fun readI16LE(bytes: ByteArray, offset: Int): Int =
    readU16LE(bytes, offset).toShort().toInt()

private fun readU32LE(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xFFL) or
        ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
        ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
        ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
