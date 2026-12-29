package io.github.myurar1a.moyorie.feature.tracking

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TTS controller configured with `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` and
 * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` per docs/04 §3.
 */
@Singleton
class TrackingTtsController @Inject constructor(
    @ApplicationContext private val context: Context,
) : TextToSpeech.OnInitListener {
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val audioManager: AudioManager?
        get() = ContextCompat.getSystemService(context, AudioManager::class.java)

    private var tts: TextToSpeech? = null
    @Volatile private var isReady: Boolean = false
    @Volatile private var pendingUtterance: Pair<String, Float>? = null
    private var activeFocusRequest: AudioFocusRequest? = null

    fun ensureInitialized() {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(context, this).apply {
                setAudioAttributes(audioAttributes)
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) { abandonFocus() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { abandonFocus() }
                    override fun onError(utteranceId: String?, errorCode: Int) { abandonFocus() }
                })
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.JAPANESE
            isReady = true
            val pending = pendingUtterance
            pendingUtterance = null
            if (pending != null) {
                speak(pending.first, pending.second)
            }
        } else {
            isReady = false
        }
    }

    fun speak(text: String, speechRate: Float) {
        ensureInitialized()
        if (!isReady) {
            pendingUtterance = text to speechRate
            return
        }
        val engine = tts ?: return
        requestFocus()
        engine.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f))
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, UUID.randomUUID().toString())
    }

    fun stop() {
        runCatching { tts?.stop() }
        abandonFocus()
    }

    fun shutdown() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        isReady = false
        pendingUtterance = null
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        abandonFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { }
            .build()
        val result = am.requestAudioFocus(request)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeFocusRequest = request
        }
    }

    private fun abandonFocus() {
        val req = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}
