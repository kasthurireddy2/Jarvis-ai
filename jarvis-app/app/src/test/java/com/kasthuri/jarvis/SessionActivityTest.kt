package com.kasthuri.jarvis

import com.kasthuri.jarvis.service.SessionActivity
import org.junit.Assert.*
import org.junit.Test

class SessionActivityTest {
    private val activity = SessionActivity(0)

    @Test fun silenceAndBackgroundWorkDoNotHoldTheDisplay() {
        activity.speechEnded(500)
        assertFalse(activity.keepScreenOn(500))
        assertEquals(500L, activity.quietTime(500, false))
        assertEquals(0L, activity.quietTime(1000, true))
        assertFalse(activity.keepScreenOn(1000))
        assertEquals(300_001L, activity.quietTime(301_001, false))
    }

    @Test fun speechRenewsTheHoldAndMissingEndIsBounded() {
        activity.speech(1000)
        assertTrue(activity.keepScreenOn(50_000))
        activity.speech(50_000)
        assertTrue(activity.keepScreenOn(95_000))
        assertFalse(activity.keepScreenOn(110_000))
    }

    @Test fun finalOnlyResultResetsIdleAndEmptyEndsCannotExtendHold() {
        activity.speech(299_000)
        activity.speechEnded(299_000)
        activity.speechEnded(303_000)
        assertEquals(2000L, activity.quietTime(301_000, false))
        assertTrue(activity.keepScreenOn(301_000))
        assertFalse(activity.keepScreenOn(304_000))
    }

    @Test fun aNewSentenceCancelsReleaseAndNewSessionsStartIdle() {
        activity.speech(1000)
        activity.speechEnded(1500)
        activity.speech(3500)
        assertTrue(activity.keepScreenOn(7000))
        assertFalse(SessionActivity(7000).keepScreenOn(7000))
    }

    @Test fun aRunningTaskHoldsTheDisplayForAFewMinutesAtMost() {
        activity.speech(1000)
        activity.speechEnded(2000)
        activity.working(60_000)
        assertTrue(activity.keepScreenOn(65_000))
        activity.working(170_000)
        assertTrue(activity.keepScreenOn(178_000))
        assertFalse(activity.keepScreenOn(1000 + SessionActivity.WORK_HOLD_MS))
        activity.working(200_000)
        assertFalse(activity.keepScreenOn(200_001))
    }
}
