package app.enduring

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val EXTRA_EXCERPT_CALENDAR = "excerpt_calendar"
internal const val EXTRA_EXCERPT_DATE = "excerpt_date"

class ExcerptSpeechActivity : ComponentActivity() {
    private var engine: TextToSpeech? = null
    private var state by mutableStateOf(SpeechState.Starting)
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = EnduringPreferences(this)
        setContent {
            EnduringTheme(preferences.themeSelection.palette(isSystemInDarkTheme())) {
                val active = state == SpeechState.Starting || state == SpeechState.Speaking
                AlertDialog(
                    onDismissRequest = ::finish,
                    title = { Text(stringResource(R.string.read_aloud)) },
                    text = { Text(stringResource(state.message)) },
                    confirmButton = {
                        TextButton(onClick = ::finish) {
                            Text(stringResource(if (active) R.string.widget_speech_stop else R.string.widget_speech_close))
                        }
                    },
                )
            }
        }
        lifecycleScope.launch {
            val excerpt = loadExcerpt()
            if (isFinishing || isDestroyed) return@launch
            if (excerpt.isNullOrBlank()) {
                state = SpeechState.NoExcerpt
                return@launch
            }
            val chunks = speechChunks(excerpt.trim(), TextToSpeech.getMaxSpeechInputLength())
                .filterNot(String::isBlank)
            engine = TextToSpeech(this@ExcerptSpeechActivity) { status ->
                // Post the callback because initialization can fail before engine is assigned.
                whileOpen {
                    val ready = engine
                    if (status == TextToSpeech.SUCCESS && ready != null) {
                        speak(ready, chunks)
                    } else {
                        state = SpeechState.Unavailable
                    }
                }
            }
        }
    }

    private suspend fun loadExcerpt(): String? {
        intent.getStringExtra(ExcerptText)?.let { return it }
        val id = intent.getStringExtra(EXTRA_EXCERPT_CALENDAR) ?: return null
        val dateText = intent.getStringExtra(EXTRA_EXCERPT_DATE) ?: return null
        return try {
            val date = LocalDate.parse(dateText)
            CalendarRepository.open(this).forDate(id, date.monthValue, date.dayOfMonth)?.body
        } catch (_: DateTimeParseException) {
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e("Enduring", "Could not load excerpt for speech", failure)
            null
        }
    }

    private fun speak(ready: TextToSpeech, chunks: List<String>) {
        ready.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())

        fun speakChunk(index: Int) {
            if (index == chunks.size) {
                state = SpeechState.Finished
            } else if (ready.speak(chunks[index], TextToSpeech.QUEUE_FLUSH, null, index.toString()) != TextToSpeech.SUCCESS) {
                state = SpeechState.Unavailable
            }
        }

        ready.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = whileOpen { state = SpeechState.Speaking }

            override fun onDone(utteranceId: String?) = whileOpen {
                utteranceId?.toIntOrNull()?.let { speakChunk(it + 1) }
            }

            @Suppress("OVERRIDE_DEPRECATION") // The listener base class still requires this overload.
            override fun onError(utteranceId: String?) = whileOpen { state = SpeechState.Unavailable }

            override fun onError(utteranceId: String?, errorCode: Int) =
                whileOpen { state = SpeechState.Unavailable }
        })
        speakChunk(0)
    }

    private fun whileOpen(action: () -> Unit) {
        main.post {
            if (!isFinishing && !isDestroyed) action()
        }
    }

    override fun onStop() {
        engine?.stop()
        if (!isChangingConfigurations) finish()
        super.onStop()
    }

    override fun onDestroy() {
        engine?.shutdown()
        engine = null
        super.onDestroy()
    }

    private enum class SpeechState(val message: Int) {
        Starting(R.string.widget_speech_starting),
        Speaking(R.string.widget_speech_speaking),
        Finished(R.string.widget_speech_finished),
        NoExcerpt(R.string.widget_speech_no_excerpt),
        Unavailable(R.string.widget_speech_unavailable),
    }

    companion object {
        private const val ExcerptText = "excerpt_text"

        internal fun intent(context: Context, calendarId: String, date: LocalDate): Intent =
            Intent(context, ExcerptSpeechActivity::class.java)
                .putExtra(EXTRA_EXCERPT_CALENDAR, calendarId)
                .putExtra(EXTRA_EXCERPT_DATE, date.toString())
    }
}
