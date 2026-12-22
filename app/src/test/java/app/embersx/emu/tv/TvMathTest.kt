package app.embersx.emu.tv

import app.embersx.data.ResolutionScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMathTest {
    private val tv4k = listOf(
        TvMode(1, 3840, 2160, 60f), TvMode(2, 3840, 2160, 30f), TvMode(3, 1920, 1080, 60f),
        TvMode(4, 1920, 1080, 120f), TvMode(5, 1280, 720, 60f), TvMode(6, 1920, 1080, 24f),
    )

    @Test fun autoCapsAt1080p60() = assertEquals(3, TvMath.pickMode(tv4k, TvOutputRes.AUTO)?.id)
    @Test fun fourKWhenAsked() = assertEquals(1, TvMath.pickMode(tv4k, TvOutputRes.P2160)?.id)
    @Test fun p720() = assertEquals(5, TvMath.pickMode(tv4k, TvOutputRes.P720)?.id)
    @Test fun noModes() = assertNull(TvMath.pickMode(emptyList(), TvOutputRes.AUTO))

    @Test fun fiftyHzTvKeepsBestResolution() {
        val pal = listOf(TvMode(1, 1920, 1080, 50f), TvMode(2, 1280, 720, 50f))
        assertEquals(1, TvMath.pickMode(pal, TvOutputRes.AUTO)?.id)
    }

    @Test fun onlyAbove60PicksLowestRate() {
        val m = listOf(TvMode(1, 1920, 1080, 144f), TvMode(2, 1920, 1080, 75f))
        assertEquals(2, TvMath.pickMode(m, TvOutputRes.AUTO)?.id)
    }

    @Test fun internalScaleFollowsTv() {
        assertEquals(ResolutionScale.X2, TvMath.scaleFor(720, TvQuality.QUALITY, ResolutionScale.X1))
        assertEquals(ResolutionScale.X3, TvMath.scaleFor(1080, TvQuality.QUALITY, ResolutionScale.X1))
        assertEquals(ResolutionScale.X5, TvMath.scaleFor(2160, TvQuality.QUALITY, ResolutionScale.X1))
        assertEquals(ResolutionScale.X1, TvMath.scaleFor(2160, TvQuality.PERFORMANCE, ResolutionScale.X3))
        assertEquals(ResolutionScale.X0_75, TvMath.scaleFor(1080, TvQuality.SAME, ResolutionScale.X0_75))
    }

    @Test fun panelOnlyWithGamepadInAuto() {
        assertTrue(TvMath.usePanel(TvControlLayout.AUTO, gamepad = true))
        assertFalse(TvMath.usePanel(TvControlLayout.AUTO, gamepad = false))
        assertTrue(TvMath.usePanel(TvControlLayout.PANEL, gamepad = false))
    }
}
