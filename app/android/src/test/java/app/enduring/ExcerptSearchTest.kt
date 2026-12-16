package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Test

class ExcerptSearchTest {
    @Test fun queryTreatsFtsOperatorsAsTextAndHandlesPunctuation() {
        assertEquals("\"compassion*\" \"or*\" \"peace*\"", keywordQuery("compassion OR (peace*)"))
        assertEquals("", keywordQuery(" ; * "))
    }
}
