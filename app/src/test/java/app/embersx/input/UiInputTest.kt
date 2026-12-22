package app.embersx.input

import android.view.InputDevice
import android.view.KeyEvent
import app.embersx.ui.components.PadKey
import app.embersx.ui.components.padKeyFor
import app.embersx.ui.components.padKeyLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiInputTest {
    @Test
    fun keyMapIsFixedAndSwapOnlyAffectsConfirmAndBack() {
        assertEquals(UiAction.CONFIRM, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(UiAction.BACK, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(UiAction.BACK, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_A, swapConfirm = true))
        assertEquals(UiAction.CONFIRM, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_B, swapConfirm = true))
        assertEquals(UiAction.OPTIONS, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_Y, swapConfirm = true))
        assertEquals(UiAction.TAB_NEXT, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(UiAction.PAGE_PREV, UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(UiAction.UP, UiKeyMap.action(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(UiKeyMap.action(KeyEvent.KEYCODE_BUTTON_MODE)) // Home é tratado pela tela de jogo
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, UiKeyMap.directionKey(UiAction.LEFT))
    }

    @Test
    fun stickHasDeadZoneAndDominantAxis() {
        assertNull(StickNavigator.directionOf(0.3f, -0.4f, 0.5f))
        assertEquals(UiAction.RIGHT, StickNavigator.directionOf(0.9f, 0.6f, 0.5f))
        assertEquals(UiAction.UP, StickNavigator.directionOf(0.2f, -0.7f, 0.5f))
        assertEquals(UiAction.DOWN, StickNavigator.directionOf(-0.55f, 0.8f, 0.5f))
    }

    @Test
    fun stickFiresOnceThenRepeatsAfterDelay() {
        val s = StickNavigator(deadZone = 0.5f, initialDelayMs = 400, repeatMs = 80)
        assertEquals(UiAction.DOWN, s.update(0f, 1f, 1000))
        assertNull(s.update(0.1f, 0.95f, 1010)) // mesma direção: não dispara de novo
        assertNull(s.poll(1399))
        assertEquals(UiAction.DOWN, s.poll(1400))
        assertNull(s.poll(1479))
        assertEquals(UiAction.DOWN, s.poll(1480))
        assertNull(s.update(0f, 0f, 1500)) // soltou
        assertNull(s.poll(2000))
        assertEquals(UiAction.LEFT, s.update(-1f, 0f, 2100))
    }

    @Test
    fun comboNeedsAllKeysHeldLongEnoughAndFiresOnce() {
        val start = KeyEvent.KEYCODE_BUTTON_START
        val select = KeyEvent.KEYCODE_BUTTON_SELECT
        val c = ComboDetector(MenuCombo.SELECT_START.keys, holdMs = 500)
        assertFalse(c.onKey(start, true, 0))
        assertFalse(c.heldLongEnough(1000)) // só um botão
        assertTrue(c.onKey(select, true, 100))
        assertFalse(c.heldLongEnough(599))
        assertTrue(c.heldLongEnough(600))
        assertFalse(c.heldLongEnough(900)) // uma vez só
        c.onKey(select, false, 950)
        assertFalse(c.heldLongEnough(2000))
        assertTrue(c.onKey(select, true, 3000)) // de novo
        assertTrue(c.heldLongEnough(3500))
        // Outras teclas não interferem.
        assertFalse(c.onKey(KeyEvent.KEYCODE_BUTTON_A, true, 3600))
        assertFalse(ComboDetector(MenuCombo.NONE.keys).onKey(start, true, 0))
    }

    @Test
    fun controllerClassification() {
        val pad = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD
        assertTrue(ControllerClassifier.isController(pad, isVirtual = false, hasAandB = true))
        assertTrue(ControllerClassifier.isController(InputDevice.SOURCE_JOYSTICK, isVirtual = false, hasAandB = true))
        assertFalse(ControllerClassifier.isController(pad, isVirtual = true, hasAandB = true))
        assertFalse(ControllerClassifier.isController(InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD, false, true))
        assertFalse(ControllerClassifier.isController(pad, isVirtual = false, hasAandB = false)) // controle remoto
    }

    @Test
    fun buttonLabels() {
        assertEquals(ButtonLabelStyle.XBOX, ButtonLabelStyle.forVendor(0x045E))
        assertEquals(ButtonLabelStyle.NINTENDO, ButtonLabelStyle.forVendor(0x057E))
        assertEquals(ButtonLabelStyle.POSITION, ButtonLabelStyle.forVendor(0x054C)) // sem os símbolos da Sony
        assertEquals(ButtonLabelStyle.POSITION, ButtonLabelStyle.forVendor(null))
        assertEquals(ButtonLabelStyle.NINTENDO, ButtonLabelStyle.resolve(ButtonLabelStyle.NINTENDO, 0x045E))

        assertEquals(PadKey.SOUTH, padKeyFor(UiAction.CONFIRM, swap = false))
        assertEquals(PadKey.EAST, padKeyFor(UiAction.CONFIRM, swap = true))
        assertEquals("A", padKeyLabel(PadKey.SOUTH, ButtonLabelStyle.XBOX))
        assertEquals("B", padKeyLabel(PadKey.SOUTH, ButtonLabelStyle.NINTENDO))
        assertNull(padKeyLabel(PadKey.SOUTH, ButtonLabelStyle.POSITION))
        assertEquals("ZR", padKeyLabel(PadKey.R2, ButtonLabelStyle.NINTENDO))
    }
}
