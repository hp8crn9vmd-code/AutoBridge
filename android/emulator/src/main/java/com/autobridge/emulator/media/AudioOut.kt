package com.autobridge.emulator.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * One AudioTrack per CarLife audio channel (MEDIA / TTS / VR), each fed from its own thread so a slow track never
 * holds the session. Gain is applied per write (ducking decided by the session).
 */
class AudioOut {
    private class Track(val rate: Int, val channels: Int, usage: Int) {
        val queue = ArrayBlockingQueue<Pair<ByteArray, Float>>(64)
        @Volatile var running = true
        val track: AudioTrack
        val thread: Thread

        init {
            val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            thread = Thread({
                try {
                    while (running) {
                        val (pcm, gain) = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        track.setVolume(gain)
                        track.write(pcm, 0, pcm.size)
                    }
                } catch (_: InterruptedException) {
                } catch (_: Exception) {
                }
            }, "audio-out").also { it.start() }
        }

        fun release() {
            running = false
            thread.interrupt()
            try {
                track.pause(); track.flush(); track.release()
            } catch (_: Exception) {
            }
        }
    }

    private val tracks = HashMap<Int, Track>()

    @Synchronized
    fun init(chan: Int, rate: Int, channels: Int, usage: Int) {
        val t = tracks[chan]
        if (t != null && t.rate == rate && t.channels == channels) return
        t?.release()
        tracks[chan] = Track(rate, channels, usage)
    }

    @Synchronized
    fun write(chan: Int, pcm: ByteArray, gain: Float) {
        val t = tracks[chan] ?: return
        if (!t.queue.offer(pcm to gain)) {
            t.queue.poll()
            t.queue.offer(pcm to gain)
        }
    }

    @Synchronized
    fun stop(chan: Int) {
        tracks[chan]?.queue?.clear()
    }

    @Synchronized
    fun release() {
        tracks.values.forEach { it.release() }
        tracks.clear()
    }
}
