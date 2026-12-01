package com.k80uu.boneconduction;

import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public final class HighGainConsentTest {
    @Before public void resetSession() { HighGainConsent.revokeAll(); }

    @Test public void boundaryIsInclusiveAndEveryHigherGainRequiresConsent() {
        assertTrue(HighGainConsent.isGainAllowed(65));
        assertFalse(HighGainConsent.isGainAllowed(66));
        assertFalse(HighGainConsent.isGainAllowed(200));
    }

    @Test public void timerRequiresFullThirtySeconds() {
        HighGainConsent consent = new HighGainConsent();
        consent.begin(66, 1_000L);
        assertEquals(30, consent.secondsRemaining(1_000L));
        assertEquals(1, consent.secondsRemaining(30_999L));
        assertFalse(consent.complete(30_999L));
        assertFalse(HighGainConsent.isGainAllowed(66));
        assertTrue(consent.complete(31_000L));
        assertTrue(HighGainConsent.isGainAllowed(66));
        assertFalse(HighGainConsent.isGainAllowed(67));
    }

    @Test public void nineTapsCannotAuthorizeButTenthCanCompleteEarly() {
        HighGainConsent consent = new HighGainConsent();
        consent.begin(80, 0L);
        for (int i = 0; i < 9; i++) consent.acceptTap();
        assertEquals(9, consent.taps());
        assertFalse(consent.complete(500L));
        assertFalse(HighGainConsent.isGainAllowed(80));
        consent.acceptTap();
        assertTrue(consent.complete(500L));
        assertTrue(HighGainConsent.isGainAllowed(80));
    }

    @Test public void restoredStateKeepsDeadlineAndTapProgress() {
        HighGainConsent restored = new HighGainConsent();
        restored.restore(100, 30_000L, 9);
        assertEquals(10, restored.secondsRemaining(20_000L));
        assertFalse(restored.complete(20_000L));
        restored.acceptTap();
        assertTrue(restored.complete(20_000L));
    }

    @Test public void cancellationCannotBeCompletedByLateTimerOrTaps() {
        HighGainConsent consent = new HighGainConsent();
        consent.begin(150, 0L);
        consent.cancel();
        for (int i = 0; i < 10; i++) consent.acceptTap();
        assertFalse(consent.complete(40_000L));
        assertFalse(HighGainConsent.isGainAllowed(150));
    }

    @Test public void eachNewAttemptStartsWithThirtySecondsAndZeroTaps() {
        HighGainConsent consent = new HighGainConsent();
        consent.begin(66, 0L);
        consent.acceptTap();
        consent.begin(90, 5_000L);
        assertEquals(0, consent.taps());
        assertEquals(30, consent.secondsRemaining(5_000L));
        assertFalse(consent.complete(30_000L));
    }
}
