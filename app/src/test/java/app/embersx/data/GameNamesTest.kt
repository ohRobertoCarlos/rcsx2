package app.embersx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameNamesTest {
    private val yaml = """
        # comentário
        SLPM-66374:
          name: "ワールドサッカーウイニングイレブン10"
          name-sort: "わーるど"
          name-en: "World Soccer Winning Eleven 10"
          region: "NTSC-J"
        SLUS-21358:
          name: "Naruto - Ultimate Ninja"
          region: "NTSC-U"
          gsHWFixes:
            halfPixelOffset: 2
        SLUS-99999:
          name: "Outro"
    """.trimIndent().lineSequence()

    @Test fun prefersEnglishNameAndReadsOnlyWanted() {
        val m = GameNames.parseGameIndex(yaml, setOf("SLPM-66374", "SLUS-21358"))
        assertEquals("World Soccer Winning Eleven 10", m["SLPM-66374"])
        assertEquals("Naruto - Ultimate Ninja", m["SLUS-21358"])
        assertEquals(2, m.size)
    }

    @Test fun serialShapedFileNames() {
        assertTrue(GameNames.titleIsSerial("SLPM 663.74", "SLPM-66374"))
        assertTrue(GameNames.titleIsSerial("SLUS-21358", "SLUS-21358"))
        assertTrue(GameNames.titleIsSerial("SCES 500.00", "SLPM-66374"))
        assertFalse(GameNames.titleIsSerial("Bomba Patch Geomatrix", "SLPM-66374"))
        assertFalse(GameNames.titleIsSerial("SLPM 663.74 Bomba", "SLPM-66374"))
    }
}

class CleanTitleTest {
    @Test fun keepsPlainNames() {
        assertEquals("Naruto - Ultimate Ninja", GameLibrary.cleanTitle("Naruto - Ultimate Ninja.iso"))
        assertEquals("Formula One 06 (Europe) (En,Fr,De,Es,It,Pt,Fi)", GameLibrary.cleanTitle("Formula One 06 (Europe) (En,Fr,De,Es,It,Pt,Fi).iso"))
    }

    @Test fun stripsOplSerialPrefix() {
        assertEquals("Naruto - Ultimate Ninja", GameLibrary.cleanTitle("SLUS_213.58.Naruto - Ultimate Ninja.iso"))
        assertEquals("Bomba Patch Geomatrix", GameLibrary.cleanTitle("SLPM-66374 Bomba Patch Geomatrix.iso"))
        assertEquals("Bomba Patch", GameLibrary.cleanTitle("SLPM_663.74_Bomba_Patch.chd"))
    }

    @Test fun serialOnlyStaysSerial() {
        assertEquals("SLUS 213.58", GameLibrary.cleanTitle("SLUS_213.58.iso"))
        assertEquals("SLPM-66374", GameLibrary.cleanTitle("SLPM-66374.iso"))
    }
}
