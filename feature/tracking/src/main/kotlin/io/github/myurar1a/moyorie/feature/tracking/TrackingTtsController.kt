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
 *
 * Threading: `speak` is called from the tracking IO thread and the main
 * thread (settings test), `onInit`/utterance callbacks from TTS binder
 * threads. All engine state is guarded by one lock, and each engine instance
 * carries an identity token: callbacks from a shut-down or replaced engine
 * are ignored instead of marking a not-yet-initialized engine ready.
 */
@Singleton
class TrackingTtsController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val audioManager: AudioManager?
        get() = ContextCompat.getSystemService(context, AudioManager::class.java)

    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var initToken: Any? = null
    private var isReady: Boolean = false
    private var pendingUtterance: Pair<String, Float>? = null
    private var activeFocusRequest: AudioFocusRequest? = null

    fun ensureInitialized() {
        synchronized(lock) { ensureInitializedLocked() }
    }

    private fun ensureInitializedLocked() {
        if (tts != null) return
        val token = Any()
        initToken = token
        val engine = try {
            TextToSpeech(context) { status -> onEngineInit(token, status) }
        } catch (_: Exception) {
            initToken = null
            return
        }
        tts = engine
        engine.setAudioAttributes(audioAttributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = abandonFocusIfCurrent(token)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = abandonFocusIfCurrent(token)
            override fun onError(utteranceId: String?, errorCode: Int) = abandonFocusIfCurrent(token)
        })
    }

    private fun onEngineInit(token: Any, status: Int) {
        synchronized(lock) {
            // Stale engine (shutdown/replaced while initializing): its result
            // says nothing about the current engine.
            if (token !== initToken) return
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                failInitializationLocked()
                return
            }
            val languageResult = engine.setLanguage(Locale.JAPANESE)
            if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                languageResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                failInitializationLocked()
                return
            }
            isReady = true
            val pending = pendingUtterance
            pendingUtterance = null
            if (pending != null) {
                speakLocked(pending.first, pending.second)
            }
        }
    }

    private fun failInitializationLocked() {
        // Drop the failed engine so a later speak() can retry initialization
        // instead of being stuck forever behind a non-null but unusable TTS.
        pendingUtterance = null
        isReady = false
        runCatching { tts?.shutdown() }
        tts = null
        initToken = null
        abandonFocusLocked()
    }

    fun speak(text: String, speechRate: Float) {
        synchronized(lock) { speakLocked(text, speechRate) }
    }

    private fun speakLocked(text: String, speechRate: Float) {
        ensureInitializedLocked()
        if (!isReady) {
            // Only the latest utterance is kept while initializing; stale
            // station announcements must not queue up behind it.
            pendingUtterance = text to speechRate
            return
        }
        val engine = tts ?: return
        requestFocusLocked()
        engine.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f))
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, UUID.randomUUID().toString())
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun stopLocked() {
        pendingUtterance = null
        runCatching { tts?.stop() }
        abandonFocusLocked()
    }

    fun shutdown() {
        synchronized(lock) {
            stopLocked()
            runCatching { tts?.shutdown() }
            tts = null
            initToken = null
            isReady = false
            pendingUtterance = null
        }
    }

    private fun requestFocusLocked() {
        val am = audioManager ?: return
        abandonFocusLocked()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { }
            .build()
        val result = am.requestAudioFocus(request)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeFocusRequest = request
        }
    }

    private fun abandonFocusIfCurrent(token: Any) {
        synchronized(lock) {
            if (token === initToken) abandonFocusLocked()
        }
    }

    private fun abandonFocusLocked() {
        val req = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}
