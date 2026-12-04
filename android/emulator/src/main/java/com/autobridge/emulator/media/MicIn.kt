package com.autobridge.emulator.media

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** The car microphone: PCM16 mono 16 kHz in 20 ms chunks, only between MIC_RECORD_*_START and MIC_RECORD_END. */
class MicIn(private val sink: (ByteArray) -> Unit, private val level: (Int) -> Unit) {
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // checked by the activity before a session starts
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
        } catch (_: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        running = true
        thread = Thread({
            try {
                rec.startRecording()
                while (running) {
                    val b = ByteArray(CHUNK)
                    var got = 0
                    while (got < CHUNK && running) {
                        val n = rec.read(b, got, CHUNK - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got == CHUNK) {
                        level(peak(b))
                        sink(b)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
                level(0)
            }
        }, "car-mic").also { it.start() }
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        thread = null
    }

    companion object {
        const val RATE = 16000
        const val CHUNK = RATE * 2 / 50   // 20 ms

        /** 0..100 */
        fun peak(pcm: ByteArray): Int {
            var m = 0
            var i = 0
            while (i + 1 < pcm.size) {
                val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
                val a = if (s < 0) -s else s
                if (a > m) m = a
                i += 2
            }
            return m * 100 / 32768
        }
    }
}
