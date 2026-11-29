package com.nextelapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionEpochTest {
    @Test
    fun advancingSessionInvalidatesPreviousToken() {
        val epoch = SessionEpoch()

        val first = epoch.advance()
        val second = epoch.advance()

        assertFalse(epoch.isCurrent(first))
        assertTrue(epoch.isCurrent(second))
    }

    @Test
    fun currentTokenRemainsValidUntilNextSession() {
        val epoch = SessionEpoch()
        val token = epoch.advance()

        assertTrue(epoch.isCurrent(token))

        epoch.advance()

        assertFalse(epoch.isCurrent(token))
    }
}
