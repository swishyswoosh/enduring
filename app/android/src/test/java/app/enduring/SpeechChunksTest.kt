package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunksTest {
    @Test
    fun prefersWordBoundariesAndPreservesTheFullPassage() {
        val passage = "One two\nthree four five"
        val chunks = speechChunks(passage, 10)
        assertEquals(listOf("One two\n", "three ", "four five"), chunks)
        assertEquals(passage, chunks.joinToString(""))
    }

    @Test
    fun splitsLongWordsWithoutBreakingSurrogatePairs() {
        val passage = "abc🌿defghij"
        val chunks = speechChunks(passage, 4)
        assertEquals(listOf("abc", "🌿de", "fghi", "j"), chunks)
        assertTrue(chunks.all { it.length <= 4 })
        assertEquals(passage, chunks.joinToString(""))
    }
}
