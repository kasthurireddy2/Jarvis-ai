package com.kasthuri.jarvis

import com.kasthuri.jarvis.service.RestrictedAccess
import com.kasthuri.jarvis.service.RestrictedAccess.Facts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictedAccessTest {
    private val installed = 1_000L
    private fun facts(
        sdk: Int = 34, source: Int = RestrictedAccess.DOWNLOADED_FILE, installedAt: Long = installed, on: Boolean = false,
        turnedOnAt: Long = 0, triedAt: Long = 0, infoAt: Long = 0,
    ) = Facts(sdk, source, installedAt, on, turnedOnAt, triedAt, infoAt)

    @Test fun theRowIsAlwaysThereOnAndroid13AndNewer() {
        for (sdk in listOf(33, 34, 35, 36)) for (source in listOf(RestrictedAccess.UNKNOWN, RestrictedAccess.LOCAL_FILE, RestrictedAccess.DOWNLOADED_FILE)) {
            assertTrue("off", RestrictedAccess.offers(facts(sdk, source)))
            assertTrue("on", RestrictedAccess.offers(facts(sdk, source, on = true)))
            assertTrue("on since the install", RestrictedAccess.offers(facts(sdk, source, on = true, turnedOnAt = 2_000)))
            assertTrue("turned off again", RestrictedAccess.offers(facts(sdk, source, turnedOnAt = 2_000)))
        }
    }

    @Test fun hiddenWhereThereIsNoSuchBlock() {
        assertFalse(RestrictedAccess.offers(facts(sdk = 32)))
        assertFalse(RestrictedAccess.offers(facts(sdk = 32, on = true)))
        assertFalse(RestrictedAccess.offers(facts(source = RestrictedAccess.STORE)))
        assertFalse(RestrictedAccess.offers(facts(source = RestrictedAccess.STORE, triedAt = 2_000)))
    }

    @Test fun itMayBlockOnlyASwitchThatIsOffAndWasNotTurnedOnSinceTheInstall() {
        assertTrue(RestrictedAccess.mayBlock(facts()))
        assertTrue(RestrictedAccess.mayBlock(facts(source = RestrictedAccess.UNKNOWN)))
        assertFalse(RestrictedAccess.mayBlock(facts(on = true)))
        assertFalse(RestrictedAccess.mayBlock(facts(turnedOnAt = 2_000)))
        assertFalse(RestrictedAccess.mayBlock(facts(sdk = 32)))
        assertFalse(RestrictedAccess.mayBlock(facts(source = RestrictedAccess.STORE)))
    }

    @Test fun anUpdateFromAFileBringsItBack() {
        assertTrue(RestrictedAccess.mayBlock(facts(installedAt = 5_000, turnedOnAt = 2_000)))
        // A try before the update says nothing about now.
        assertEquals(1, RestrictedAccess.next(facts(installedAt = 5_000, triedAt = 2_000, infoAt = 3_000)))
    }

    @Test fun theStepsFollowEachOther() {
        assertEquals(1, RestrictedAccess.next(facts()))
        assertEquals(2, RestrictedAccess.next(facts(triedAt = 2_000)))
        assertEquals(3, RestrictedAccess.next(facts(triedAt = 2_000, infoAt = 3_000)))
        assertEquals(0, RestrictedAccess.next(facts(triedAt = 2_000, on = true)))
        // Still off after the third step: back to App info.
        assertEquals(2, RestrictedAccess.next(facts(triedAt = 4_000, infoAt = 3_000)))
    }

    @Test fun theReportSaysHowItWasInstalled() {
        assertEquals("may block the switch, installed from a downloaded file", RestrictedAccess.line(facts()))
        assertEquals("switched on since the last install, installed from a file", RestrictedAccess.line(facts(source = RestrictedAccess.LOCAL_FILE, turnedOnAt = 2_000)))
        assertEquals("not checked since the last install, installed from a file", RestrictedAccess.line(facts(source = RestrictedAccess.LOCAL_FILE, on = true)))
        assertEquals("not on this Android version, installed from an unnamed source", RestrictedAccess.line(facts(sdk = 31, source = RestrictedAccess.UNKNOWN)))
    }
}
