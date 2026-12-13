/*  Copyright (C) 2026 Zebsi235

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler;

import java.util.function.LongSupplier;

/**
 * Notices when the watch has lost its keys for this phone while the phone still
 * holds a bond: a bond wipe, the safe-pair escape or a reflash on the watch.
 *
 * Every Kepler characteristic needs an encrypted link, so the phone's stale
 * keys fail exactly the security step: links end with an authentication or
 * encryption status and never get as far as initialising. Two such links in
 * a row, with no successful initialisation in between, are enough to offer
 * "pair again". A weak radio link fails differently (supervision timeout), and
 * one successful initialisation clears the count.
 */
public final class F91KeplerBondWatch {
    /** Failed links in a row before the user is asked to pair again. */
    static final int SUSPECT_AFTER = 2;

    private int failedLinks;
    private boolean authFailureThisLink;
    private boolean initializedThisLink;
    private boolean offered;
    private boolean lastLinkRefused;
    private boolean refusedHinted;
    private boolean linkUp;
    /** When the current (or last) link came up. */
    private long linkUpAt;
    private boolean bondFailedThisLink;
    private boolean pairingAbandonedThisLink;
    /** When a possible refusal came while no link was up; {@link #NONE} if not. */
    private long refusedWithoutLinkAt = NONE;
    /** When a cancelled or unanswered pairing came while no link was up; {@link #NONE} if not. */
    private long abandonedWithoutLinkAt = NONE;

    private static final long NONE = Long.MIN_VALUE;
    /**
     * How long a refused pairing with no link up still belongs to the next link.
     * Adding the watch from GB's discovery screen pairs first and connects about
     * a second later ("connect anyway"); that link is the one to judge.
     */
    static final long CARRY_REFUSAL_MS = 30_000;

    private final LongSupplier clockMs;

    public F91KeplerBondWatch() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    F91KeplerBondWatch(final LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    /**
     * Disconnect reasons (HCI codes, as onConnectionStateChange reports them)
     * that mean "the keys did not work". The same numbers mean other things as
     * GATT statuses, so reads and writes use {@link #isSecurityGattStatus}.
     */
    static boolean isSecurityDisconnect(final int status) {
        switch (status) {
            case 0x05: // authentication failure
            case 0x06: // PIN or key missing: the peer has no key for us
            case 0x3D: // connection terminated due to MIC failure
            case 0x89: // GATT_AUTH_FAIL, as some stacks report it on disconnect
                return true;
            default:
                return false;
        }
    }

    /** Intent extra with the reason a pairing ended without a bond (hidden API name). */
    static final String EXTRA_UNBOND_REASON = "android.bluetooth.device.extra.REASON";

    /**
     * Whether a pairing that ended without a bond (BOND_BONDING to BOND_NONE)
     * may be the watch refusing it. A 3.3.7 watch outside its pairing window
     * answers "pairing not supported", which Android reports as rejected or
     * failed. Cancelled prompts, timeouts and a dropped link are not a refusal:
     * the watch may have no phone at all, so the press hint would be wrong.
     * An unknown or missing reason counts as a possible refusal.
     */
    static boolean mayBeRefusal(final int unbondReason) {
        switch (unbondReason) {
            case 3: // UNBOND_REASON_AUTH_CANCELED: the user cancelled the prompt
            case 4: // UNBOND_REASON_REMOTE_DEVICE_DOWN: the link went away
            case 5: // UNBOND_REASON_DISCOVERY_IN_PROGRESS
            case 6: // UNBOND_REASON_AUTH_TIMEOUT: nobody answered the prompt
            case 8: // UNBOND_REASON_REMOTE_AUTH_CANCELED
                return false;
            default:
                return true;
        }
    }

    /** GATT read/write statuses that mean "the link is not secure enough". */
    static boolean isSecurityGattStatus(final int status) {
        switch (status) {
            case 0x05: // GATT_INSUFFICIENT_AUTHENTICATION
            case 0x0F: // GATT_INSUFFICIENT_ENCRYPTION
            case 0x89: // GATT_AUTH_FAIL
                return true;
            default:
                // not 0x06: as a GATT status that is REQUEST_NOT_SUPPORTED
                return false;
        }
    }

    public synchronized void onLinkUp() {
        // A second "link up" with no link down in between (a repeated callback)
        // is still the same link: what happened on it so far must not be lost.
        carryUnjudgedLink();
        if (!linkUp) {
            // a repeat keeps the first time: the carry window counts from it
            linkUpAt = clockMs.getAsLong();
        }
        linkUp = true;
        authFailureThisLink = false;
        initializedThisLink = false;
        bondFailedThisLink = false;
        pairingAbandonedThisLink = false;
        // A pairing result from just before this link (GB's discovery screen
        // pairs first, then connects anyway) is judged when this link ends, not
        // taken now: GB may drop this link unjudged and connect again.
    }

    /**
     * The support for this watch went away (device removed, service stopped,
     * or GB's discovery screen restarting the first connect) without a
     * link-down callback: no link is up any more. A pairing result from that
     * link was never judged, so it carries to the next link like one that
     * came with no link up.
     */
    public synchronized void onSupportGone() {
        carryUnjudgedLink();
        linkUp = false;
        authFailureThisLink = false;
        initializedThisLink = false;
        bondFailedThisLink = false;
        pairingAbandonedThisLink = false;
    }

    /** A link that ends without being judged hands its pairing result on. */
    private void carryUnjudgedLink() {
        if (!linkUp || initializedThisLink) {
            return;
        }
        if (bondFailedThisLink) {
            refusedWithoutLinkAt = clockMs.getAsLong();
            abandonedWithoutLinkAt = NONE;
        } else if (pairingAbandonedThisLink) {
            abandonedWithoutLinkAt = clockMs.getAsLong();
            refusedWithoutLinkAt = NONE;
        }
    }

    /** Whether a pairing result stamped at {@code at} belongs to the current link. */
    private boolean carriedIntoThisLink(final long at) {
        return at != NONE && linkUpAt - at <= CARRY_REFUSAL_MS;
    }

    /**
     * Android's pairing on this link ended without a bond for a reason that is
     * not a refusal (prompt cancelled or unanswered, link lost; see
     * {@link #mayBeRefusal}). The encrypted write that started it then fails
     * too, but that failure is not the watch refusing, so this link is not one.
     * The news may also come just after the link went down (or after the next
     * link is up): then it takes back that link's refusal, unless the hint for
     * it was already shown.
     */
    public synchronized void onPairingAbandoned() {
        if (linkUp) {
            pairingAbandonedThisLink = true;
            bondFailedThisLink = false;   // the latest pairing result wins
        } else {
            abandonedWithoutLinkAt = clockMs.getAsLong();
        }
        // also when a new link is already up: the news may be about the last one
        lastLinkRefused = false;
        refusedWithoutLinkAt = NONE;
    }

    /**
     * Android's pairing with the watch ended without a bond (BOND_BONDING to
     * BOND_NONE). A 3.3.7 watch outside its pairing window answers the pairing
     * request with "pairing not supported"; Android started that pairing on its
     * own, so no read or write fails and the link ends with an ordinary status.
     * With no link up the news is about the link that just ended, or about the
     * next one: GB's discovery screen pairs before it connects.
     *
     * @return true when the link is already down, so the caller should check
     *         {@link #takeRefusedPairing} now rather than at the next link down
     */
    public synchronized boolean onBondFailed() {
        if (linkUp) {
            bondFailedThisLink = true;
            // the latest pairing result wins: a cancel carried in from before
            // this link does not hide a refusal on it
            pairingAbandonedThisLink = false;
            abandonedWithoutLinkAt = NONE;
            return false;
        }
        lastLinkRefused = true;
        refusedWithoutLinkAt = clockMs.getAsLong();
        abandonedWithoutLinkAt = NONE;
        return true;
    }

    /**
     * A read or write on this link failed; status as Android reported it.
     * Returns true when it failed the security step before initialising.
     */
    public synchronized boolean onOperationStatus(final int status) {
        if (isSecurityGattStatus(status)) {
            authFailureThisLink = true;
            return !initializedThisLink;
        }
        return false;
    }

    /** What a link that failed the security step before initialising should do next. */
    public enum StuckLink { NONE, WAIT, DROP }

    /**
     * A security failure aborts the initialisation transaction but need not end
     * the link: Android may keep it up, and Gadgetbridge then shows "Connecting"
     * forever. Asked a few seconds after such a failure: wait while Android is
     * still pairing (dropping the link would cancel the pairing), otherwise
     * drop the link so the usual reconnect runs, with the new keys if pairing
     * just finished, and so {@link #onLinkDown} counts the failed link.
     *
     * @param bonding whether Android is pairing with the watch right now
     */
    public synchronized StuckLink stuckLink(final boolean bonding) {
        if (initializedThisLink || !authFailureThisLink) {
            return StuckLink.NONE;
        }
        return bonding ? StuckLink.WAIT : StuckLink.DROP;
    }

    public synchronized void onInitialized() {
        initializedThisLink = true;
        failedLinks = 0;
        offered = false;
        lastLinkRefused = false;
        refusedHinted = false;
        refusedWithoutLinkAt = NONE;
        abandonedWithoutLinkAt = NONE;
    }

    /**
     * The link (or a connect attempt) ended. Returns true exactly once per
     * episode: when the user should be offered "pair again".
     *
     * @param status the disconnect status from onConnectionStateChange
     * @param bonded whether Android still holds a bond for the watch; without
     *               one, the next connect simply pairs anew and nothing is stale
     */
    public synchronized boolean onLinkDown(final int status, final boolean bonded) {
        final boolean failed = !initializedThisLink && (authFailureThisLink || isSecurityDisconnect(status));
        if (linkUp) {
            // A pairing result from just before this link belongs to it, unless
            // one on the link itself came later (that one cleared the other).
            final boolean bondFailed = bondFailedThisLink
                    || (!pairingAbandonedThisLink && carriedIntoThisLink(refusedWithoutLinkAt));
            final boolean abandoned = pairingAbandonedThisLink
                    || (!bondFailedThisLink && carriedIntoThisLink(abandonedWithoutLinkAt));
            refusedWithoutLinkAt = NONE;     // judged now: used by this link only
            abandonedWithoutLinkAt = NONE;
            // No bond and the security step or the pairing itself failed: the watch
            // refused to pair (3.3.7 outside the window the lower-left press opens);
            // see takeRefusedPairing.
            lastLinkRefused = !bonded && !abandoned
                    && (failed || (!initializedThisLink && bondFailed));
        } else if (bonded) {
            // a connect attempt that never came up, or a repeated link-down:
            // with a bond there is nothing to hint, now or for the next link
            lastLinkRefused = false;
            refusedWithoutLinkAt = NONE;
            abandonedWithoutLinkAt = NONE;
        } else if (failed && !(abandonedWithoutLinkAt != NONE
                && clockMs.getAsLong() - abandonedWithoutLinkAt <= CARRY_REFUSAL_MS)) {
            // without a bond it can add a refusal (unless a cancel came last)
            // but not take back one already noted
            lastLinkRefused = true;
        }
        linkUp = false;
        authFailureThisLink = false;
        initializedThisLink = false;
        bondFailedThisLink = false;
        pairingAbandonedThisLink = false;
        if (!bonded || !failed) {
            if (!bonded) {
                failedLinks = 0;
            }
            return false;
        }
        failedLinks++;
        if (failedLinks >= SUSPECT_AFTER && !offered) {
            offered = true;
            return true;
        }
        return false;
    }

    /**
     * After {@link #onLinkDown}: true exactly once per episode when that link
     * had no bond and failed the security step or the pairing (or a pairing
     * failed while no link was up), i.e. the watch would not pair
     * with this phone. One successful initialisation starts a new episode.
     */
    public synchronized boolean takeRefusedPairing() {
        if (!lastLinkRefused || refusedHinted) {
            return false;
        }
        refusedHinted = true;
        return true;
    }

    /** For the log: why no press hint was shown after a link went down. */
    public synchronized String describe() {
        return "refused " + lastLinkRefused + " hinted " + refusedHinted + " link up " + linkUp
                + " refusal carried " + (refusedWithoutLinkAt != NONE)
                + " cancel carried " + (abandonedWithoutLinkAt != NONE);
    }

    synchronized int failedLinks() {
        return failedLinks;
    }
}
