package com.powerwatch.service

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import com.powerwatch.data.EventType
import java.util.Locale

/** Speaks power events aloud: "light chali gayi hai" with a reminder to switch off heavy appliances, and "light aa gayi hai". */
class VoiceAnnouncer(
    context: Context,
    private val repeats: () -> Int = { 3 },
    private val gapSec: () -> Int = { 3 },
) {
    @Volatile private var ready = false
    private var urdu = false
    private val pending = ArrayDeque<String>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            setup()
            synchronized(pending) {
                ready = true
                while (pending.isNotEmpty()) speakNow(pending.removeFirst())
            }
        }
    }

    private fun setup() {
        tts.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        val r = tts.setLanguage(Locale("ur", "PK"))
        urdu = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        if (!urdu) tts.setLanguage(Locale("en", "IN"))
    }

    /** Phrase for an event type, or null if that event is not voiced. */
    fun phrase(type: String): String = when (type) {
        EventType.SWITCH_OFF -> if (urdu) "لائٹ چلی گئی ہے۔ گیزر، ہیٹر اور پمپ بند کر دیں" else "light chali gayi hai. geyser, heater aur pump band kar dein"
        EventType.SWITCH_ON -> if (urdu) "لائٹ آ گئی ہے" else "light aa gayi hai"
        else -> ""
    }

    fun announce(type: String) {
        val text = phrase(type)
        if (text.isEmpty()) return
        speak(text)
    }

    fun speak(text: String) {
        synchronized(pending) { if (ready) speakNow(text) else pending.addLast(text) }
    }

    /** Says the phrase `repeats` times with a `gapSec` pause between. A new event flushes any repeats still queued. */
    private fun speakNow(text: String) {
        repeat(repeats().coerceAtLeast(1)) { i ->
            if (i > 0) tts.playSilentUtterance(gapSec().coerceAtLeast(0) * 1000L, TextToSpeech.QUEUE_ADD, "pw-gap-$i")
            tts.speak(text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "pw-voice-$i")
        }
    }


    val usingUrdu: Boolean get() = urdu
    val isReady: Boolean get() = ready

    /** Plays both phrases back to back. Returns false while the engine is still starting. */
    fun test(): Boolean {
        if (!ready) return false
        tts.speak(phrase(EventType.SWITCH_OFF), TextToSpeech.QUEUE_FLUSH, null, "pw-test-off")
        tts.speak(phrase(EventType.SWITCH_ON), TextToSpeech.QUEUE_ADD, null, "pw-test-on")
        return true
    }

    fun shutdown() { runCatching { tts.stop(); tts.shutdown() } }
}
