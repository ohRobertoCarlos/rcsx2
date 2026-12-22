package app.embersx.ui.console

import app.embersx.ui.components.playedAgo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConsoleHomeTest {
    private val titles = listOf("Ace Combat", "Ape Escape", "Burnout", "Bully", "Bomba Patch", "God of War", "007 Agent")

    @Test
    fun initials() {
        assertEquals("A", initialOf("ace combat"))
        assertEquals("#", initialOf("007 Agent"))
        assertEquals("#", initialOf("  "))
        assertEquals("#", initialOf("Ékō")) // fora de A–Z vai para "#"
    }

    @Test
    fun jumpForwardGoesToNextInitial() {
        assertEquals(2, jumpIndex(titles, 0, forward = true)) // A → B
        assertEquals(2, jumpIndex(titles, 1, forward = true))
        assertEquals(5, jumpIndex(titles, 3, forward = true)) // B → G
        assertEquals(6, jumpIndex(titles, 6, forward = true)) // fim: fica no último
    }

    @Test
    fun jumpBackGoesToStartOfPreviousGroup() {
        assertEquals(2, jumpIndex(titles, 5, forward = false)) // G → início dos B
        assertEquals(0, jumpIndex(titles, 3, forward = false)) // B → início dos A
        assertEquals(0, jumpIndex(titles, 1, forward = false)) // já nos A: vai ao começo
        assertEquals(0, jumpIndex(emptyList(), 0, forward = true))
    }

    @Test
    fun playedAgoTexts() {
        val day = 86_400_000L
        val now = 1_000 * day
        assertNull(playedAgo(null, now))
        assertEquals("jogado hoje", playedAgo(now - 1000, now))
        assertEquals("jogado ontem", playedAgo(now - day, now))
        assertEquals("jogado há 5 dias", playedAgo(now - 5 * day, now))
        assertEquals("jogado há 2 meses", playedAgo(now - 65 * day, now))
        assertEquals("jogado há mais de um ano", playedAgo(now - 400 * day, now))
    }
}
