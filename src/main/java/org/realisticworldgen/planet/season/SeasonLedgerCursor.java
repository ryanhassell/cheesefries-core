package org.realisticworldgen.planet.season;

import java.util.function.LongSupplier;

/**
 * SN-7a, advisor edit 5 (SEASONS 4.1, 5.5): the cursor the season service reports to the ledger consumer registry (SN-19
 * hands the {@link #supplier()} to {@code PrecipitationRouterService.registerConsumer}).
 *
 * <ul>
 *   <li>A LIVE service reports the cursor of the SNAPSHOT that the next save writes, never its live stepping cursor: the
 *       router acknowledges slices up to the reported cursor after a save, so a live cursor ahead of the written snapshot
 *       would let it free a slice whose effect a crash then loses.</li>
 *   <li>A DEAD or DISABLED service (not started, the JVM flag off, the worker died, the field never became ready) reports
 *       the ledger head, so a cosmetic service can never pin retention.</li>
 * </ul>
 *
 * Pure: the three values are supplied by the server adapter.
 */
public final class SeasonLedgerCursor {
    /** Reported when there is no ledger at all (no atmosphere, a cube): nothing is retained, so nothing can be pinned. */
    public static final long NO_LEDGER = Long.MAX_VALUE;

    private final LongSupplier ledgerHead;
    private volatile boolean alive;
    private volatile long snapshotCursor = Long.MIN_VALUE;

    /** @param ledgerHead the end tick of the newest deposited ledger slice, or {@link #NO_LEDGER}; read only when not alive */
    public SeasonLedgerCursor(LongSupplier ledgerHead) {
        if (ledgerHead == null) throw new IllegalArgumentException("ledger head supplier required");
        this.ledgerHead = ledgerHead;
    }

    /** The service is up: its field is ready and its worker runs. */
    public void markAlive() {
        alive = true;
    }

    /** The service is dead or disabled: report the ledger head from now on. */
    public void markDead() {
        alive = false;
    }

    public boolean alive() {
        return alive;
    }

    /** Records the cursor of the snapshot that the next save will write (a loaded blob, or the worker's latest encode). */
    public void snapshotWritten(long cursor) {
        snapshotCursor = cursor;
    }

    public long snapshotCursor() {
        return snapshotCursor;
    }

    /** What the router reads at the start of a save. */
    public long report() {
        long s = snapshotCursor;
        if (!alive || s == Long.MIN_VALUE) return ledgerHead.getAsLong();
        return s;
    }

    public LongSupplier supplier() {
        return this::report;
    }
}
