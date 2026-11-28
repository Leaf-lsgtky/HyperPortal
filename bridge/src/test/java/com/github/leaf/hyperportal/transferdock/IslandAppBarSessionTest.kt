// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.leaf.hyperportal.transferdock

import org.junit.Assert.*
import org.junit.Test

class IslandAppBarSessionTest {
    @Test fun expansionSurvivesLossOfSummaryBounds() {
        val session = IslandAppBarSession()
        assertTrue(session.begin())
        assertTrue(session.requestExpansion())
        assertFalse(session.begin()) // duplicate state-1 broadcasts during animation
        assertEquals(IslandAppBarSession.Phase.EXPANDING, session.phase)
        session.expanded()
        assertTrue(session.claimDrop(true))
        assertFalse(session.claimDrop(true))
    }

    @Test fun noTargetOrAnimationOnlyDropIsRejectedAndTerminal() {
        for (expand in listOf(false, true)) {
            val session = IslandAppBarSession()
            session.begin()
            session.requestExpansion()
            if (expand) session.expanded()
            assertFalse(session.claimDrop(false))
            assertFalse(session.begin())
            assertFalse(session.claimDrop(true))
        }
        val session = IslandAppBarSession()
        session.begin()
        session.requestExpansion()
        assertFalse(session.claimDrop(true)) // fake transition view is not interactive
    }

    @Test fun cancellationCannotBeRevivedUntilANewPayload() {
        val session = IslandAppBarSession()
        session.begin()
        session.finish()
        session.expanded()
        assertFalse(session.active)
        assertFalse(session.begin())
        session.prepare()
        assertTrue(session.begin())
    }

    @Test fun failedNativeExpansionCanRetryWithoutLosingTheDrag() {
        val session = IslandAppBarSession()
        session.begin()
        session.requestExpansion()
        session.expansionFailed()
        assertTrue(session.active)
        assertTrue(session.requestExpansion())
        session.expanded()
        assertTrue(session.claimDrop(true))
    }
}
