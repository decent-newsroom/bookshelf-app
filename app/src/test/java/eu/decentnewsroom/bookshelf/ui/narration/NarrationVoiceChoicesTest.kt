package eu.decentnewsroom.bookshelf.ui.narration

import eu.decentnewsroom.bookshelf.narration.NarrationVoice
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationVoiceChoicesTest {
    private val canadian = NarrationVoice("reader-2", "fr-CA")
    private val french = NarrationVoice("reader-1", "fr-FR")
    private val english = NarrationVoice("Alex", "en-US")
    private val regions = linkedMapOf("us" to Locale.US, "fr" to Locale.FRANCE, "ca" to Locale.CANADA_FRENCH)

    @Test fun piperPrefersExactBookRegionEvenWhenAnotherVariantIsInstalled() {
        assertEquals("ca", suggestedPiperId(regions, setOf("fr"), Locale.CANADA_FRENCH, Locale.US))
        assertEquals("fr", suggestedPiperId(regions, setOf("ca"), Locale.FRANCE, Locale.CANADA_FRENCH))
    }

    @Test fun piperPrefersInstalledLanguageThenDeviceRegionWhenBookOmitsRegion() {
        assertEquals("fr", suggestedPiperId(regions, setOf("fr"), Locale.FRENCH, Locale.CANADA_FRENCH))
        assertEquals("ca", suggestedPiperId(regions, setOf("us"), Locale.FRENCH, Locale.CANADA_FRENCH))
        assertEquals("ca", suggestedPiperId(regions, emptySet(), null, Locale.CANADA_FRENCH))
    }

    @Test fun piperRequiresExplicitAlternativeForUnsupportedBookLanguage() {
        assertNull(suggestedPiperId(regions, setOf("fr"), Locale.GERMAN, Locale.US))
        assertNull(suggestedPiperId(regions, emptySet(), null, Locale.GERMAN))
        assertNull(suggestedPiperId(emptyMap(), emptySet(), null, Locale.US))
        assertEquals("fr", suggestedPiperId(regions, setOf("fr"), null, Locale.GERMAN))
    }

    @Test fun exactLocaleThenLanguageThenOtherInstalledVoices() {
        val choices = narrationVoiceChoices(listOf(english, french, canadian), Locale.CANADA_FRENCH)
        assertEquals(listOf(canadian, french, english), choices.map { it.voice })
    }

    @Test fun unsupportedPublicationLanguageKeepsExplicitAlternativesSearchable() {
        val choices = narrationVoiceChoices(listOf(english, french), Locale.GERMAN)
        assertEquals(english, choices.single { it.matches("alex") }.voice)
        assertEquals(french, choices.single { it.matches("FR-fr") }.voice)
        assertTrue(choices.all { it.matches(it.name) })
    }

    @Test fun installedMatchingPacksRankFirstAndAMissingLanguageStaysDiscoverable() {
        val frenchVoices = listOf(canadian, french)
        val installed = packPriority(frenchVoices, Locale.FRANCE, installed = true)
        val available = packPriority(frenchVoices, Locale.FRANCE, installed = false)
        val wrongLanguage = packPriority(listOf(english), Locale.FRANCE, installed = true)
        assertTrue(installed < available)
        assertTrue(available < wrongLanguage)
    }

    @Test fun filterIncludesRegionalVariantsAndDisambiguatesRepeatedVoiceNames() {
        val shared = NarrationVoice("Alex", "fr-CA")
        val choices = narrationVoiceChoices(listOf(shared, english, french), Locale.FRANCE)
        assertEquals(listOf(french, shared), filterVoiceChoices(choices, Locale.FRENCH, "").map { it.voice })
        assertEquals(shared, filterVoiceChoices(choices, Locale.FRANCE, " alex ").single().voice)
        assertEquals(2, filterVoiceChoices(choices, null, "ALEX").size)
        assertTrue(filterVoiceChoices(choices, Locale.GERMAN, "").isEmpty())
    }
}
