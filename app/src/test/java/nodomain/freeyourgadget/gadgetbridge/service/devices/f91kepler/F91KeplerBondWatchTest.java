package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class F91KeplerBondWatchTest {
    private static final int TIMEOUT = 0x08, KEY_MISSING = 0x06, AUTH = 0x05,
            ENCRYPTION = 0x0F, MIC = 0x3D, AUTH_FAIL = 0x89, GATT_ERROR = 0x85;

    private static boolean link(final F91KeplerBondWatch w, final int downStatus, final boolean bonded) {
        w.onLinkUp();
        return w.onLinkDown(downStatus, bonded);
    }

    @Test
    public void twoKeyFailuresInARowOfferPairAgainOnce() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        assertFalse(link(w, KEY_MISSING, true));
        assertTrue(link(w, KEY_MISSING, true));
        assertFalse("offered once per episode", link(w, KEY_MISSING, true));
    }

    @Test
    public void aFailedEncryptedWriteCountsEvenWhenTheLinkEndsPlainly() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        for (int i = 0; i < 2; i++) {
            w.onLinkUp();
            w.onOperationStatus(ENCRYPTION);
            assertEquals(i == 1, w.onLinkDown(0x13, true));
        }
    }

    @Test
    public void radioDropsNeverLookLikeALostBond() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        for (int i = 0; i < 10; i++) {
            assertFalse(link(w, TIMEOUT, true));
            assertFalse(link(w, GATT_ERROR, true));
        }
        assertEquals(0, w.failedLinks());
    }

    @Test
    public void aGoodLinkInBetweenResetsTheCountAndTheOffer() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        assertFalse(link(w, AUTH, true));
        w.onLinkUp();
        w.onInitialized();
        assertFalse(w.onLinkDown(TIMEOUT, true));
        assertFalse(link(w, MIC, true));
        assertTrue(link(w, AUTH_FAIL, true));
        w.onLinkUp();
        w.onInitialized();
        w.onLinkDown(TIMEOUT, true);
        assertFalse(link(w, AUTH, true));
        assertTrue("a new episode may offer again", link(w, AUTH, true));
    }

    @Test
    public void aSecurityFailureAfterInitialisationIsNotAStaleBond() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        for (int i = 0; i < 3; i++) {
            w.onLinkUp();
            w.onInitialized();
            w.onOperationStatus(AUTH);
            assertFalse(w.onLinkDown(AUTH, true));
        }
    }

    @Test
    public void withoutABondNothingIsStale() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        assertFalse(link(w, KEY_MISSING, false));
        assertFalse(link(w, KEY_MISSING, false));
        assertEquals(0, w.failedLinks());
    }

    @Test
    public void anUnsupportedRequestIsNotAKeyFailure() {
        // GATT 0x06 = REQUEST_NOT_SUPPORTED on a read/write, unlike HCI 0x06 on a disconnect
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        for (int i = 0; i < 3; i++) {
            w.onLinkUp();
            w.onOperationStatus(0x06);
            assertFalse(w.onLinkDown(0x13, true));
        }
        assertEquals(0, w.failedLinks());
    }

    @Test
    public void aLinkStuckAfterASecurityFailureWaitsForPairingThenDrops() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        assertEquals(F91KeplerBondWatch.StuckLink.NONE, w.stuckLink(false));
        assertTrue("before initialising", w.onOperationStatus(AUTH));
        assertEquals(F91KeplerBondWatch.StuckLink.WAIT, w.stuckLink(true));
        assertEquals(F91KeplerBondWatch.StuckLink.DROP, w.stuckLink(false));
        // the dropped link is then counted like any other failed one
        assertFalse(w.onLinkDown(0x16, true));
        assertEquals(1, w.failedLinks());
    }

    @Test
    public void anInitialisedLinkIsNeverDropped() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onInitialized();
        assertFalse("after initialising", w.onOperationStatus(AUTH));
        assertEquals(F91KeplerBondWatch.StuckLink.NONE, w.stuckLink(false));
        assertFalse("not a security status", w.onOperationStatus(GATT_ERROR));
    }

    @Test
    public void aNewLinkForgetsTheLastLinksSecurityFailure() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onOperationStatus(AUTH);
        w.onLinkUp();
        assertEquals(F91KeplerBondWatch.StuckLink.NONE, w.stuckLink(false));
    }

    // --- 3.3.7: the watch refuses to pair outside the press window ---------

    @Test
    public void anUnbondedLinkThatFailsSecurityIsARefusedPairing() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onOperationStatus(ENCRYPTION);
        assertFalse("never a pair-again offer without a bond", w.onLinkDown(0x13, false));
        assertTrue(w.takeRefusedPairing());
        assertFalse("said once per episode", w.takeRefusedPairing());
        w.onLinkUp();
        w.onOperationStatus(AUTH);
        w.onLinkDown(0x13, false);
        assertFalse("still the same episode", w.takeRefusedPairing());
    }

    @Test
    public void aRefusalByDisconnectStatusCountsToo() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        link(w, AUTH, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aWeakLinkOrABondedFailureIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        link(w, TIMEOUT, false);
        assertFalse(w.takeRefusedPairing());
        link(w, KEY_MISSING, true);
        assertFalse("a bonded failure is the pair-again case", w.takeRefusedPairing());
    }

    @Test
    public void aSuccessfulSetupStartsANewEpisode() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        link(w, AUTH, false);
        assertTrue(w.takeRefusedPairing());
        w.onLinkUp();
        w.onInitialized();
        w.onLinkDown(0x13, true);
        assertFalse(w.takeRefusedPairing());
        link(w, AUTH, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aFailureAfterSetupIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onInitialized();
        w.onOperationStatus(ENCRYPTION);
        w.onLinkDown(0x13, false);
        assertFalse(w.takeRefusedPairing());
    }

    // As on the rig with 3.3.7-rc3: Android starts the pairing itself, the
    // watch answers 0x05, no read or write fails and the link ends with 8 or 22.
    @Test
    public void aFailedPairingOnAnOrdinaryLinkDropIsARefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        assertFalse("checked at link down", w.onBondFailed());
        assertFalse(w.onLinkDown(TIMEOUT, false));
        assertTrue(w.takeRefusedPairing());
        w.onLinkUp();
        w.onBondFailed();
        w.onLinkDown(0x16, false);
        assertFalse("still the same episode", w.takeRefusedPairing());
    }

    @Test
    public void aFailedPairingAfterTheLinkIsDownIsARefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onLinkDown(TIMEOUT, false);
        assertFalse(w.takeRefusedPairing());
        assertTrue("checked right away", w.onBondFailed());
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aFailedPairingDoesNotCarryOverToTheNextLink() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onBondFailed();
        w.onLinkDown(TIMEOUT, false);
        // not taken: the next link must decide on its own
        w.onLinkUp();
        w.onLinkDown(TIMEOUT, false);
        assertFalse("the failed pairing belonged to the earlier link", w.takeRefusedPairing());
    }

    @Test
    public void aPairingThatFailsAfterSetupIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onInitialized();
        w.onBondFailed();
        w.onLinkDown(TIMEOUT, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void cancelledTimedOutOrDroppedPairingIsNoRefusal() {
        // AUTH_CANCELED, REMOTE_DEVICE_DOWN, DISCOVERY_IN_PROGRESS, AUTH_TIMEOUT, REMOTE_AUTH_CANCELED
        for (final int reason : new int[]{3, 4, 5, 6, 8}) {
            assertFalse("reason " + reason, F91KeplerBondWatch.mayBeRefusal(reason));
        }
        // AUTH_FAILED, AUTH_REJECTED ("pairing not supported"), REMOVED (stack default), missing
        for (final int reason : new int[]{1, 2, 9, -1}) {
            assertTrue("reason " + reason, F91KeplerBondWatch.mayBeRefusal(reason));
        }
    }

    @Test
    public void cancelledPairingWhoseWriteFailsIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onPairingAbandoned();      // the user cancelled Android's prompt
        w.onLinkDown(AUTH, false);   // so the encrypted write failed too
        assertFalse(w.takeRefusedPairing());
        // the next link really is refused: hint
        w.onLinkUp();
        w.onLinkDown(AUTH, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void cancelReportedAfterTheLinkWentDownTakesTheRefusalBack() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onLinkDown(AUTH, false);   // the write failed and the link dropped first
        w.onPairingAbandoned();      // then Android says the prompt was cancelled
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void cancelReportedAfterTheNextLinkIsUpTakesTheRefusalBack() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch();
        w.onLinkUp();
        w.onLinkDown(AUTH, false);
        w.onLinkUp();                // reconnected before the news came
        w.onPairingAbandoned();
        assertFalse(w.takeRefusedPairing());
    }

    // As on the rig (KEP-273, fresh add from GB's discovery screen): Android's
    // pairing is refused (reason 2) before GB connects anyway; that link's
    // encrypted write hangs and Android drops it with 22.
    @Test
    public void aRefusalJustBeforeTheLinkBelongsToThatLink() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onBondFailed();            // no link yet, no support yet
        now[0] += 1_500;
        w.onLinkUp();                // "connect anyway"
        now[0] += 5_000;
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void anOldRefusalDoesNotCarryToALaterLink() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onBondFailed();
        now[0] += F91KeplerBondWatch.CARRY_REFUSAL_MS + 1;
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        // the hint for the refusal itself is the receiver's call, at once;
        // the late link must not bring it back
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aCarriedRefusalThenASuccessfulSetupIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onInitialized();
        w.onLinkDown(TIMEOUT, true);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aCancelledPairingBeforeTheLinkIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onPairingAbandoned();      // first setup: the user cancelled Android's prompt
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aCancelBeforeTheLinkCoversThatLinksFailedWrite() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onPairingAbandoned();      // first setup, prompt cancelled; then "connect anyway"
        w.onLinkUp();
        w.onOperationStatus(ENCRYPTION);
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
        // only that link: a later refused link still gets the hint
        now[0] += 1_000;
        w.onLinkUp();
        w.onOperationStatus(ENCRYPTION);
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aRefusalOnTheLinkWinsOverACarriedCancel() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onPairingAbandoned();      // cancelled before the link
        w.onLinkUp();
        w.onBondFailed();            // then refused on this link
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aCarriedRefusalIsUsedByOneLinkOnly() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onPairingAbandoned();      // then cancelled on this link after all
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertFalse("not carried twice", w.takeRefusedPairing());
    }

    @Test
    public void afterTheSupportIsGoneAPairingFailsWithNoLink() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onLinkUp();
        w.onSupportGone();           // the device was removed while connected
        assertTrue("no link up: checked right away", w.onBondFailed());
        assertTrue(w.takeRefusedPairing());
    }

    // KEP-276: GB's discovery screen restarts the first connect a second after
    // the refused pairing (disconnect, then connect again), so the first
    // support's link is closed without being judged. The refusal must reach
    // the link that is judged.
    @Test
    public void aRefusalOutlivesALinkClosedWithoutBeingJudged() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onBondFailed();            // before any support
        now[0] += 100;
        w.onLinkUp();                // first support
        now[0] += 900;
        w.onSupportGone();           // "connect anyway" disposes it
        now[0] += 500;
        w.onLinkUp();                // second support
        now[0] += 5_000;
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aRefusalOnALinkClosedWithoutBeingJudgedCarriesOn() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onLinkUp();
        w.onBondFailed();            // refused on the first support's link
        w.onSupportGone();
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aCancelOnALinkClosedWithoutBeingJudgedCarriesOn() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onPairingAbandoned();      // the latest news: cancelled
        w.onSupportGone();
        w.onLinkUp();
        w.onOperationStatus(ENCRYPTION);
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aRepeatedLinkUpKeepsTheRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onLinkUp();                // the same link reported twice
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aRepeatedLinkDownDoesNotTakeTheRefusalBack() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        w.onLinkDown(0x16, false);   // a second callback, or a failed connect attempt
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aCarriedRefusalIsNotUsedAgainAfterItsLinkWasJudged() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
        w.onInitialized();           // a later good setup: new episode
        w.onLinkDown(0x08, true);
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aCancelAfterARefusalOnAnUnjudgedLinkWins() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onLinkUp();
        w.onBondFailed();
        w.onPairingAbandoned();      // the latest news on that link
        w.onSupportGone();
        w.onLinkUp();
        w.onLinkDown(0x16, false);
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aFailedConnectAttemptAfterACancelIsNoRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onPairingAbandoned();      // first setup cancelled
        w.onLinkDown(AUTH, false);   // a connect attempt that never came up
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aBondedLinkDownWithNoLinkUpHasNoHint() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();            // no support listening
        w.onLinkDown(TIMEOUT, true); // the phone has a bond again
        assertFalse(w.takeRefusedPairing());
    }

    @Test
    public void aLateRepeatOfLinkUpKeepsTheCarryWindow() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onBondFailed();
        now[0] += 1_000;
        w.onLinkUp();
        now[0] += F91KeplerBondWatch.CARRY_REFUSAL_MS;
        w.onLinkUp();                // the same link reported again, late
        w.onLinkDown(0x16, false);
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void anOldCancelDoesNotHideALaterFailedConnectAttempt() {
        final long[] now = {1_000};
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> now[0]);
        w.onPairingAbandoned();
        now[0] += F91KeplerBondWatch.CARRY_REFUSAL_MS + 1;
        w.onLinkDown(AUTH, false);   // a connect attempt that never came up
        assertTrue(w.takeRefusedPairing());
    }

    @Test
    public void aBondedLinkDownDropsACarriedRefusal() {
        final F91KeplerBondWatch w = new F91KeplerBondWatch(() -> 0);
        w.onBondFailed();
        w.onLinkDown(TIMEOUT, true); // bonded, no link up
        w.onLinkUp();                // the bond is removed again, a plain drop
        w.onLinkDown(TIMEOUT, false);
        assertFalse(w.takeRefusedPairing());
    }
}
