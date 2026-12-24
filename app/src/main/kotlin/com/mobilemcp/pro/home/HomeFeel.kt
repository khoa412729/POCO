package com.mobilemcp.pro.home

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.VolumeShaper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** What the owner can have struck, and how long it goes on ringing. Each pair is a folder of sounds in assets/feel. */
internal enum class Tone(val label: String, val about: String) {
    PEARL("Xà cừ", "Thép ngân rền, bên trên là mảnh xà cừ va nhau."), TITAN("Titan", "Thép nặng, gõ sâu rồi ngân rền."),
    PLASMA("Plasma", "Kim loại chạy bằng điện, vọng qua hai tai."), ORBIT("Quỹ đạo", "Vòng thép giữa khoảng không, trong và xa.")
}
internal enum class Ringing(val label: String) { SHORT("Ngân vừa"), LONG("Ngân dài"), LONGEST("Rất dài") }

/**
 * What a touch sounds and feels like: struck metal of the owner's choice, and a matching pulse.
 * The sounds follow the media volume, so the owner hears them with the ringer on vibrate; the speaker button changes or silences them.
 */
internal class HomeFeel(private val context: Context) {
    private class Voice(val track: AudioTrack, val name: String) { var fade: VolumeShaper? = null }
    private val main = Handler(Looper.getMainLooper())
    private val voices = ConcurrentHashMap<String, Voice>()
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    @Volatile private var generation = 0
    private var ticks = 0
    /** A sound asked for before it was unpacked; it plays as soon as it is ready. */
    @Volatile private var wanted: Pair<String, Int>? = null
    var sound: Boolean
        get() = prefs.getBoolean("sound", true)
        set(value) { prefs.edit().putBoolean("sound", value).apply(); if (value) open() else close(true) }
    val tone get() = Tone.values().firstOrNull { it.name == prefs.getString("tone", null) } ?: Tone.PEARL
    val ringing get() = Ringing.values().firstOrNull { it.name == prefs.getString("ringing", null) } ?: Ringing.LONG

    /** Changes the metal or its ringing and lets the owner hear it at once. */
    fun choose(tone: Tone = this.tone, ringing: Ringing = this.ringing) {
        val same = sound && tone == this.tone && ringing == this.ringing && voices.isNotEmpty()
        prefs.edit().putBoolean("sound", true).putString("tone", tone.name).putString("ringing", ringing.name).apply()
        if (same) return play("ring", 1)
        close(true); wanted = "ring" to 1; pulse("ring"); open()
    }

    /** Unpacks the sounds beside the screen, the ones a finger can reach first at the front. */
    fun open() {
        if (!sound || voices.isNotEmpty()) return
        val mine = ++generation; val folder = folder(tone, ringing); val first = wanted
        val all = SOUNDS.flatMap { (name, n) -> List(n) { name to it } }.sortedBy { it != first }
        thread(name = "home-sounds", priority = Thread.MIN_PRIORITY + 1) {
            for (key in all) {
                if (generation != mine) return@thread
                val (name, k) = key
                val voice = runCatching { Voice(track(unpack("$folder/${name}_$k.ogg")), name) }.onFailure { android.util.Log.w("POCOHome", "Sound: " + it.javaClass.simpleName) }.getOrNull() ?: continue
                synchronized(this) { if (generation == mine) voices["${name}_$k"] = voice else voice.track.release() }
                if (key == wanted) main.post { if (key == wanted) { wanted = null; play(name, k, false) } }
            }
        }
    }
    /** [gently] lets what is still ringing fade out instead of cutting it. */
    fun close(gently: Boolean = false) {
        val old = synchronized(this) { generation++; wanted = null; voices.values.toList().also { voices.clear() } }
        for (v in old) if (gently && v.track.playState == AudioTrack.PLAYSTATE_PLAYING) { hush(v); main.postDelayed({ v.track.release() }, 340) } else v.track.release()
    }

    fun play(name: String, k: Int = 0, felt: Boolean = true) {
        if (felt) pulse(name); if (!sound) return
        val n = SOUNDS.getValue(name); val voice = voices[name + "_" + if (name == "tick") ticks++ % n else k.coerceIn(0, n - 1)] ?: return
        runCatching {
            // A hand on the bell: a stop silences everything, a new ring takes over from the last.
            for (other in voices.values) if (other !== voice && other.track.playState == AudioTrack.PLAYSTATE_PLAYING && (name == "off" || name == "stop" || other.name == name && name != "step")) hush(other)
            voice.fade?.close(); voice.fade = null
            voice.track.stop(); voice.track.reloadStaticData(); voice.track.play()
        }
    }
    private fun hush(v: Voice) {
        if (v.fade != null) return
        val fade = v.track.createVolumeShaper(VolumeShaper.Configuration.Builder().setDuration(260).setCurve(floatArrayOf(0f, 1f), floatArrayOf(1f, 0f)).build())
        v.fade = fade; fade.apply(VolumeShaper.Operation.PLAY)
        main.postDelayed({ if (v.fade === fade) runCatching { v.track.stop(); fade.close(); v.fade = null } }, 300)
    }

    private fun pulse(name: String) {
        val (times, force) = PULSES[name] ?: return
        val effect = VibrationEffect.createWaveform(times, force, -1)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) vibrator?.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)) else vibrator?.vibrate(effect)
        }
    }

    private class Pcm(val bytes: ByteArray, val rate: Int, val channels: Int)
    private fun track(p: Pcm) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(p.rate)
            .setChannelMask(if (p.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(p.bytes.size).build().also { it.write(p.bytes, 0, p.bytes.size) }

    private fun unpack(file: String): Pcm {
        val source = MediaExtractor(); var codec: MediaCodec? = null
        try {
            context.assets.openFd(file).use { source.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            val format = source.getTrackFormat(0); source.selectTrack(0)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!); codec = c
            c.configure(format, null, null, 0); c.start()
            val out = ByteArrayOutputStream(1 shl 20); val info = MediaCodec.BufferInfo(); var fed = false; var chunk = ByteArray(0)
            while (true) {
                if (!fed) c.dequeueInputBuffer(5000).takeIf { it >= 0 }?.let { slot ->
                    val n = source.readSampleData(c.getInputBuffer(slot)!!, 0); fed = n < 0
                    c.queueInputBuffer(slot, 0, maxOf(0, n), maxOf(0L, source.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0); if (!fed) source.advance()
                }
                val slot = c.dequeueOutputBuffer(info, 5000); if (slot < 0) continue
                if (chunk.size < info.size) chunk = ByteArray(info.size)
                c.getOutputBuffer(slot)!!.run { position(info.offset); get(chunk, 0, info.size) }; out.write(chunk, 0, info.size); c.releaseOutputBuffer(slot, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return Pcm(out.toByteArray(), format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        } finally { codec?.release(); source.release() }
    }

    companion object {
        /** Every sound and its number of variants, the ones a finger can reach first at the front. */
        val SOUNDS = linkedMapOf("ring" to 4, "press" to 1, "glide" to 1, "drawer" to 2, "tick" to 2, "step" to 6, "off" to 1, "on" to 1, "need" to 1, "stop" to 1, "done" to 1)
        fun folder(tone: Tone, ringing: Ringing) = "feel/${tone.name.lowercase(Locale.ROOT)}/${ringing.name.lowercase(Locale.ROOT)}"
        /** Milliseconds on and off in turn, with the strength of each. */
        private val PULSES: Map<String, Pair<LongArray, IntArray>> = mapOf(
            "tick" to (longArrayOf(10) to intArrayOf(150)), "glide" to (longArrayOf(6) to intArrayOf(70)),
            "press" to (longArrayOf(8, 20, 14) to intArrayOf(200, 0, 110)), "drawer" to (longArrayOf(12) to intArrayOf(120)),
            "ring" to (longArrayOf(16, 26, 10, 26, 6) to intArrayOf(230, 0, 120, 0, 55)), "step" to (longArrayOf(14, 40, 8) to intArrayOf(190, 0, 80)),
            "done" to (longArrayOf(10, 30, 14, 30, 20, 30, 46) to intArrayOf(90, 0, 140, 0, 190, 0, 255)), "stop" to (longArrayOf(38, 24, 10) to intArrayOf(255, 0, 90)),
            "need" to (longArrayOf(45, 80, 60) to intArrayOf(210, 0, 255)),
            "on" to (longArrayOf(6, 60, 8, 45, 10, 32, 12, 22, 34) to intArrayOf(60, 0, 100, 0, 140, 0, 185, 0, 255)),
            "off" to (longArrayOf(30, 40, 18, 70, 12, 110, 6) to intArrayOf(255, 0, 170, 0, 100, 0, 45)))
    }
}
