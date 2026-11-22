package com.example.meditationapplication

import com.example.meditationapplication.data.remote.QuoteDto
import com.example.meditationapplication.data.repository.Quote
import com.example.meditationapplication.data.repository.toQuoteOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuoteTest {
    @Test
    fun `звичайна цитата`() {
        assertEquals(Quote("Be here now.", "Ram Dass"), QuoteDto(" Be here now. ", "Ram Dass").toQuoteOrNull())
    }

    @Test
    fun `невідомий автор не показується`() {
        assertEquals(Quote("Peace.", null), QuoteDto("Peace.", "Unknown").toQuoteOrNull())
    }

    @Test
    fun `повідомлення про ліміт і порожній текст ігноруються`() {
        assertNull(QuoteDto("Too many requests.", "zenquotes.io").toQuoteOrNull())
        assertNull(QuoteDto("  ", "Author").toQuoteOrNull())
    }
}
