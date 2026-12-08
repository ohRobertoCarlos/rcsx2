package app.embersx.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun compareVersions() {
        assertEquals(0, UpdateChecker.compare("0.1.0", "0.1.0"))
        assertEquals(0, UpdateChecker.compare("0.1", "0.1.0"))
        assertTrue(UpdateChecker.compare("0.2.0", "0.1.9") > 0)
        assertTrue(UpdateChecker.compare("0.10.0", "0.9.0") > 0) // numérico, não alfabético
        assertTrue(UpdateChecker.compare("1.0", "0.99.99") > 0)
        assertTrue(UpdateChecker.compare("0.1.0", "0.1.1") < 0)
        assertEquals(0, UpdateChecker.compare("0.2.0-beta", "0.2.0"))
    }

    @Test
    fun cleanNotesJoinsWrappedLinesAndStripsMarkdown() {
        val body = """
            Primeira versão pública do RCSX2, um emulador baseado no
            [PCSX2](https://github.com/PCSX2/pcsx2), com recompiladores do
            [ARMSX2](https://github.com/ARMSX2/ARMSX2).

            > **O app não inclui BIOS nem jogos.** Use os seus
            > próprios.

            ## Instalar
            1. Baixe o `RCSX2-0.1.0.apk`.
            * Abra o arquivo e permita
              a instalação.

            | Coluna | Valor |
            | --- | --- |
            | a | b |
        """.trimIndent()

        val lines = UpdateChecker.cleanNotes(body).lines()

        assertEquals(
            listOf(
                "Primeira versão pública do RCSX2, um emulador baseado no PCSX2, com recompiladores do ARMSX2.",
                "O app não inclui BIOS nem jogos. Use os seus próprios.",
                "## Instalar",
                "- Baixe o RCSX2-0.1.0.apk.",
                "- Abra o arquivo e permita a instalação.",
            ),
            lines,
        )
        assertFalse(lines.any { it.contains("|") })
    }
}
