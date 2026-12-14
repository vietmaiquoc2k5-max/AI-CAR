package com.aidrive.gpspilot72

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {
    @Test fun vietnameseHasEquivalentAccentedAndPlainQueries() {
        assertEquals(SearchText.matchQuery("Nguyễn Huệ"), SearchText.matchQuery("nguyen hue"))
        assertEquals("dai lo vo van kiet", SearchText.fold("Đại lộ Võ Văn Kiệt"))
    }
    @Test fun operatorsAreQuotedAsWordsAndPunctuationCannotEscapeQuery() {
        assertEquals("\"or\"* \"1\"*", SearchText.matchQuery("\" OR 1 --"))
        assertEquals("", SearchText.matchQuery(" * \" -- "))
    }
}
