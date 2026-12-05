package com.autobridge.app.aa

/**
 * AA music PCM (48 kHz, stereo) before sending to CarLife MEDIA: equalizer, resampling to the MEDIA INIT rate and logging
 * of settings changes (EQ, rate, packet size). Moved out of [AaBridgeCore] without changing logic or log strings (ADR 0109);
 * called under the core lock.
 */
internal class MediaPcmChain(
    private val log: (String, Boolean) -> Unit,
    /** Equalizer settings are read on every buffer: they change from the UI on the fly. */
    private val eq: () -> EqSettings,
) {
    private var resampler: MusicResampler? = null    // null at 48000: PCM goes as is
    private var rateLogged = SOURCE_RATE
    private var chunkLogged = CarlifeAudio.MAX_CHUNK
    private val equalizer = Equalizer(SOURCE_RATE, 2)
    private var eqLogged: EqSettings? = null

    /** New CarLife session: rate and packet log anew, resampler tail reset. */
    fun newSession() {
        rateLogged = SOURCE_RATE
        chunkLogged = CarlifeAudio.MAX_CHUNK
        resampler?.reset()
    }

    /** MEDIA INIT at [rate]: every new INIT is a stream from scratch. [why] - the reason for non-48 kHz, for the log. */
    fun onInit(rate: Int, why: () -> String) {
        resampler = if (rate == SOURCE_RATE) null else resampler?.takeIf { it.outRate == rate }?.also { it.reset() } ?: MusicResampler(rate)
        if (rate != SOURCE_RATE && rate != rateLogged) {
            log("BRIDGE музыка $rate Гц, ресэмпл $SOURCE_RATE→$rate (${why()})", true)
        }
        rateLogged = rate
    }

    /** Equalizer (in place, in [pcm]) and resampling; an empty result - the resampler buffers its input, nothing to send. */
    fun process(pcm: ByteArray): ByteArray {
        val e = eq()
        if (e != eqLogged) {
            eqLogged = e
            log("BRIDGE EQ: ${if (e.isFlat) "без обработки" else "полосы ${e.bandsCsv()} дБ, preamp ${e.preamp} дБ"}", false)
        }
        equalizer.update(e)
        equalizer.process(pcm)
        return resampler?.process(pcm) ?: pcm
    }

    /** MEDIA packet size from the setting: logged on change. */
    fun noteChunk(chunkMax: Int) {
        if (chunkMax != chunkLogged) {
            chunkLogged = chunkMax
            log("BRIDGE музыка: пакеты по $chunkMax Б (настройка)", true)
        }
    }

    companion object {
        const val SOURCE_RATE = 48000
    }
}
