package app.embersx.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModePolicyTest {
    private val pad1 = ControllerInfo(5, "Pad 1", 0x045E, 1, "d1")
    private val pad2 = ControllerInfo(6, "Pad 2", 0x057E, 2, "d2")

    private fun state(
        pref: UiModePref = UiModePref.AUTO,
        auto: Boolean = false,
        ask: Boolean = true,
        ignored: Set<String> = emptySet(),
        declined: Set<String> = emptySet(),
    ) = ModePolicy.State(pref, auto, ask, ignored, declined)

    @Test
    fun modeFromPreference() {
        assertEquals(UiMode.TOUCH, ModePolicy.mode(UiModePref.AUTO, false))
        assertEquals(UiMode.CONSOLE, ModePolicy.mode(UiModePref.AUTO, true))
        assertEquals(UiMode.CONSOLE, ModePolicy.mode(UiModePref.CONSOLE, false))
        assertEquals(UiMode.TOUCH, ModePolicy.mode(UiModePref.TOUCH, true))
    }

    @Test
    fun newControllerAsksOnlyInAutoTouch() {
        assertEquals(pad1, ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state()).askSwitchFor)
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(pref = UiModePref.TOUCH)).askSwitchFor)
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(pref = UiModePref.CONSOLE)).askSwitchFor)
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(ask = false)).askSwitchFor)
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(auto = true)).askSwitchFor)
    }

    @Test
    fun ignoredAndDeclinedControllersDoNotAsk() {
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(ignored = setOf("d1"))).askSwitchFor)
        assertNull(ModePolicy.onControllersChanged(emptyList(), listOf(pad1), state(declined = setOf("d1"))).askSwitchFor)
        // Um segundo controle, diferente, pergunta.
        assertEquals(pad2, ModePolicy.onControllersChanged(listOf(pad1), listOf(pad1, pad2), state(declined = setOf("d1"))).askSwitchFor)
        // O mesmo controle que já estava conectado não pergunta de novo.
        assertNull(ModePolicy.onControllersChanged(listOf(pad1), listOf(pad1), state()).askSwitchFor)
    }

    @Test
    fun lastControllerLeavingOffersRevertOnlyAfterAutoSwitch() {
        assertTrue(ModePolicy.onControllersChanged(listOf(pad1), emptyList(), state(auto = true)).offerRevert)
        assertFalse(ModePolicy.onControllersChanged(listOf(pad1, pad2), listOf(pad2), state(auto = true)).offerRevert)
        assertFalse(ModePolicy.onControllersChanged(listOf(pad1), emptyList(), state(auto = false)).offerRevert)
        assertFalse(ModePolicy.onControllersChanged(listOf(pad1), emptyList(), state(pref = UiModePref.CONSOLE)).offerRevert)
    }
}
