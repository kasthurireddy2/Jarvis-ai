package com.kasthuri.jarvis

import com.kasthuri.jarvis.ui.BarStyle
import com.kasthuri.jarvis.ui.IslandSpot
import com.kasthuri.jarvis.ui.PhoneIsland
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the island goes on different phones, when it moves below the phone's own, and the style setting. */
class CompactBarTest {
    // A 1080 px wide phone at density 3, status bar 90 px.
    private val width = 1080
    private val bar = 90
    private val density = 3f

    @Test fun middleCameraIsWrapped() {
        val camera = IslandSpot.Cut(507, 24, 573, 90)
        val spot = IslandSpot.place(width, bar, listOf(camera), density, phoneIsland = false)
        assertEquals(IslandSpot.Fit.AROUND_CAMERA, spot.fit)
        assertEquals(camera.centerX, spot.centerX)
        // The camera sits inside the island, with room on both sides of it.
        assertTrue(spot.top <= camera.top)
        assertTrue(spot.top + spot.height >= camera.bottom)
        assertTrue(spot.gap > camera.width)
    }

    @Test fun cornerCameraIsLeftAlone() {
        val camera = IslandSpot.Cut(40, 24, 106, 90)
        val spot = IslandSpot.place(width, bar, listOf(camera), density, phoneIsland = false)
        assertEquals(IslandSpot.Fit.BESIDE_CAMERA, spot.fit)
        assertEquals(width / 2, spot.centerX)
        assertEquals(0, spot.gap)
    }

    @Test fun noCameraHoleGetsASmallIslandAtTheTop() {
        val spot = IslandSpot.place(width, bar, emptyList(), density, phoneIsland = false)
        assertEquals(IslandSpot.Fit.NO_CAMERA, spot.fit)
        assertEquals(width / 2, spot.centerX)
        assertTrue(spot.top >= 0 && spot.top < bar)
    }

    @Test fun sideCutoutInLandscapeDoesNotCount() {
        val side = IslandSpot.Cut(0, 500, 90, 580)
        val spot = IslandSpot.place(2400, bar, listOf(side), density, phoneIsland = false)
        assertEquals(IslandSpot.Fit.NO_CAMERA, spot.fit)
    }

    @Test fun phoneIslandBusyMovesOursBelowIt() {
        val camera = IslandSpot.Cut(507, 24, 573, 90)
        val spot = IslandSpot.place(width, bar, listOf(camera), density, phoneIsland = true)
        assertEquals(IslandSpot.Fit.BELOW_PHONE_ISLAND, spot.fit)
        assertTrue(spot.top > camera.bottom)
        assertTrue(spot.top >= bar)
    }

    @Test fun songOrCallMustLastBeforeTheIslandMoves() {
        val island = PhoneIsland()
        assertFalse(island.check(mediaPlaying = true, inCall = false, weSpeak = false))
        assertFalse(island.busy)
        assertTrue(island.check(mediaPlaying = true, inCall = false, weSpeak = false))
        assertTrue(island.busy)
        // Back up only after it has stopped for a moment too.
        assertFalse(island.check(mediaPlaying = false, inCall = false, weSpeak = false))
        assertTrue(island.check(mediaPlaying = false, inCall = false, weSpeak = false))
        assertFalse(island.busy)
    }

    @Test fun ourOwnVoiceIsNotASong() {
        val island = PhoneIsland()
        repeat(5) { island.check(mediaPlaying = true, inCall = false, weSpeak = true) }
        assertFalse(island.busy)
        repeat(2) { island.check(mediaPlaying = false, inCall = true, weSpeak = true) }
        assertTrue(island.busy)
    }

    @Test fun fullBarStaysTheDefault() {
        assertEquals(BarStyle.FULL, BarStyle.of(null))
        assertEquals(BarStyle.FULL, BarStyle.of("something old"))
        assertEquals(BarStyle.PILL, BarStyle.of("pill"))
        assertEquals(BarStyle.ISLAND, BarStyle.of("island"))
    }
}
