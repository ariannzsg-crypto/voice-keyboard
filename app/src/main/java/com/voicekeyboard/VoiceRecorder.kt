package com.voicekeyboard

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records 16 kHz mono PCM16 audio from the microphone and hands every chunk to [onChunk]
 * as base64 (little-endian PCM16), which is the format the tinyasr engine page expects.
 */
class VoiceRecorder(
    private val onChunk: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    fun start(): Boolean {
        if (running.get()) return true
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            onError("AudioRecord buffer size $minBuffer")
            return false
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK * 2 * 2)
            )
        } catch (e: Exception) {
            onError(e.message ?: "AudioRecord failed")
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            onError("microphone unavailable")
            return false
        }
        try {
            rec.startRecording()
        } catch (e: Exception) {
            rec.release()
            onError(e.message ?: "startRecording failed")
            return false
        }
        record = rec
        running.set(true)
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                val buf = ShortArray(CHUNK)
                while (running.get()) {
                    val n = try {
                        rec.read(buf, 0, buf.size)
                    } catch (e: Exception) {
                        -1
                    }
                    if (n > 0) {
                        onChunk(encode(buf, n))
                    } else if (n < 0) {
                        if (running.get()) onError("microphone read error ($n)")
                        break
                    }
                }
            } finally {
                try {
                    rec.release()
                } catch (_: Exception) {
                }
            }
        }, "voice-recorder").apply { start() }
        return true
    }

    /** Stops recording. The reader thread releases the AudioRecord when its read loop ends. */
    fun stop() {
        if (!running.getAndSet(false)) return
        val rec = record
        record = null
        try {
            rec?.stop()
        } catch (_: Exception) {
        }
    }

    private fun encode(buf: ShortArray, n: Int): String {
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val s = buf[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHUNK = 4096
    }
}
