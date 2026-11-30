package com.geminikeyboard.ime

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Records 16kHz 16-bit mono PCM audio and wraps it as WAV.
 * Supports both single-shot recording and live VAD-aware chunked streaming.
 */
class AudioRecorderHelper {

    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private val pcmStream = ByteArrayOutputStream()

    @Volatile
    var isRecording: Boolean = false
        private set

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        liveChunkCallback: ((ByteArray) -> Unit)? = null,
        onAmplitude: (Int) -> Unit = {},
        onError: (String) -> Unit = {}
    ): Boolean {
        if (isRecording) return false

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            onError("میکروفون دستگاه قابل راه‌اندازی نیست.")
            return false
        }

        val bufferSize = maxOf(minBuf * 2, 4096)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )
        } catch (e: Exception) {
            onError("خطا در دسترسی به میکروفون: ${e.localizedMessage}")
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onError("مقداردهی میکروفون ناموفق بود. مجوز میکروفون را بررسی کنید.")
            return false
        }

        synchronized(pcmStream) { pcmStream.reset() }
        audioRecord = recorder
        isRecording = true
        recorder.startRecording()

        recordingJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(bufferSize)
            var speechDetectedInChunk = false
            var silenceMs = 0L
            var chunkStartMs = System.currentTimeMillis()
            val bytesPerMs = (SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8)) / 1000.0

            while (isActive && isRecording) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val rms = computeRms(buffer, read)
                    onAmplitude(rms)

                    synchronized(pcmStream) {
                        pcmStream.write(buffer, 0, read)
                    }

                    if (liveChunkCallback != null) {
                        val frameMs = (read / bytesPerMs).toLong()
                        if (rms >= SPEECH_RMS_THRESHOLD) {
                            speechDetectedInChunk = true
                            silenceMs = 0L
                        } else if (speechDetectedInChunk) {
                            silenceMs += frameMs
                        }

                        val elapsedMs = System.currentTimeMillis() - chunkStartMs
                        val shouldFlush =
                            (speechDetectedInChunk && silenceMs >= PAUSE_FLUSH_MS && elapsedMs >= MIN_CHUNK_MS) ||
                                (speechDetectedInChunk && elapsedMs >= MAX_LIVE_CHUNK_MS)

                        if (shouldFlush) {
                            val chunkPcm = synchronized(pcmStream) {
                                val bytes = pcmStream.toByteArray()
                                pcmStream.reset()
                                bytes
                            }
                            speechDetectedInChunk = false
                            silenceMs = 0L
                            chunkStartMs = System.currentTimeMillis()
                            if (chunkPcm.size > 3200) {
                                liveChunkCallback(wrapPcmAsWav(chunkPcm))
                            }
                        }
                    }
                }
            }
        }
        return true
    }

    fun stopAndGetWav(): ByteArray {
        isRecording = false
        recordingJob?.cancel()
        recordingJob = null

        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null

        val pcmData = synchronized(pcmStream) {
            val bytes = pcmStream.toByteArray()
            pcmStream.reset()
            bytes
        }
        if (pcmData.size < 1600) return ByteArray(0)
        return wrapPcmAsWav(pcmData)
    }

    fun cancel() {
        isRecording = false
        recordingJob?.cancel()
        recordingJob = null
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
        synchronized(pcmStream) { pcmStream.reset() }
    }

    private fun computeRms(data: ByteArray, length: Int): Int {
        var sum = 0.0
        val sampleCount = length / 2
        if (sampleCount == 0) return 0
        var i = 0
        while (i + 1 < length) {
            val sample = ((data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xFF)).toShort()
            sum += sample * sample
            i += 2
        }
        return sqrt(sum / sampleCount).toInt()
    }

    private fun wrapPcmAsWav(pcm: ByteArray): ByteArray {
        val totalDataLen = pcm.size + 36
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)

        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(CHANNELS.toShort())
        header.putInt(SAMPLE_RATE)
        header.putInt(byteRate)
        header.putShort((CHANNELS * BITS_PER_SAMPLE / 8).toShort())
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)

        val wav = ByteArray(44 + pcm.size)
        System.arraycopy(header.array(), 0, wav, 0, 44)
        System.arraycopy(pcm, 0, wav, 44, pcm.size)
        return wav
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val SPEECH_RMS_THRESHOLD = 450
        private const val PAUSE_FLUSH_MS = 850L
        private const val MIN_CHUNK_MS = 1200L
        private const val MAX_LIVE_CHUNK_MS = 5000L
    }
}
