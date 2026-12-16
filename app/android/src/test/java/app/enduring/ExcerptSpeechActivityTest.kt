package app.enduring

import android.content.Intent
import android.os.Looper
import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExcerptSpeechActivityTest {
    @Test fun readAloudClosesAfterTheLastChunk() {
        val firstChunk = "a".repeat(TextToSpeech.getMaxSpeechInputLength())
        val lastChunk = "The end."
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, ExcerptSpeechActivity::class.java)
            .putExtra("excerpt_text", firstChunk + lastChunk)

        Robolectric.buildActivity(ExcerptSpeechActivity::class.java, intent).use { controller ->
            val activity = controller.setup().get()
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            val engine = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
            assertFalse(activity.isFinishing)

            engine.onInitListener.onInit(TextToSpeech.SUCCESS)
            main.idle()

            assertEquals(listOf(firstChunk, lastChunk), engine.spokenTextList)
            assertTrue("Read Aloud should close after speech finishes", activity.isFinishing)
        }
    }
}
