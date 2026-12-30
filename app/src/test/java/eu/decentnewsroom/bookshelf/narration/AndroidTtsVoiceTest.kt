package eu.decentnewsroom.bookshelf.narration

import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class AndroidTtsVoiceTest {
    @Test
    fun preservesExactVoiceAndLanguageVariant() {
        val locale = Locale.forLanguageTag("zh-Hant-TW")
        val voice = installedOfflineVoice("local-1", locale, false, emptySet())
        assertEquals(NarrationVoice("local-1", "zh-Hant-TW"), voice)
    }

    @Test
    fun excludesNetworkOnlyMissingDataAndUnknownStatus() {
        val missing = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        assertNull(installedOfflineVoice("voice", Locale.US, true, emptySet()))
        assertNull(installedOfflineVoice("voice", Locale.US, false, missing))
        assertNull(installedOfflineVoice("voice", Locale.US, false, null))
        assertNull(installedOfflineVoice("voice", Locale.ROOT, false, emptySet()))
        assertNull(installedOfflineVoice(" ", Locale.US, false, emptySet()))
    }
}
