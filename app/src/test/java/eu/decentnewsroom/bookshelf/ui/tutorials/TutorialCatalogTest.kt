package eu.decentnewsroom.bookshelf.ui.tutorials

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialCatalogTest {
    @Test
    fun everyStepHasExactlyOneBundledExample() {
        val tutorials = TutorialCatalog.topics.map(TutorialCatalog::get)
        assertEquals(TutorialDestination.MyBooks, TutorialTopic.ImportEpubs.destination)
        val steps = tutorials.flatMap { it.steps }
        tutorials.forEach { tutorial ->
            assertEquals(tutorial.steps.size, tutorial.steps.map { it.id }.distinct().size)
        }
        val examples = steps.map { requireNotNull(it.example) { "Missing example for ${it.id}" } }
        assertEquals(TutorialExample.entries.toSet(), examples.toSet())
        assertEquals(examples.size, examples.distinct().size)
        assertTrue(TutorialExample.entries.all { it.descriptionRes != 0 })
        assertEquals(TutorialExample.entries.size, TutorialExample.entries.map { it.descriptionRes }.distinct().size)
    }

    @Test
    fun drawableNeedsADescriptionAndCannotCompeteWithAnExample() {
        val step = TutorialStep(id = "drawable", titleRes = 1, bodyRes = 2, illustrationRes = 3, descriptionRes = 4)
        assertThrows(IllegalArgumentException::class.java) { step.copy(descriptionRes = null) }
        assertThrows(IllegalArgumentException::class.java) { step.copy(example = TutorialExample.ReaderControls) }
    }
}
