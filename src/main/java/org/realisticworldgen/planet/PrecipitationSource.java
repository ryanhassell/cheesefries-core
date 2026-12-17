package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

/**
 * The pure authority a {@link PrecipitationRouter} reads (PHASE3-TASKS P3-1, ATMOSPHERE-DESIGN 5.2): the live
 * precipitation ledger of the atmosphere. No Minecraft imports.
 *
 * <p>The router converts the ledger's answers into the ledger's own
 * {@link org.realisticworldgen.planet.atmosphere.CellPrecipitation} (liquid and solid exactly, plus the
 * {@code complete} and {@code timed} flags) so a consumer sees one record type.
 */
public interface PrecipitationSource {

    /**
     * The live ledger (implemented by the atmosphere's immutable {@code LedgerView}). Reads only: a source never
     * mutates or blocks. Ticks are weather-clock ticks.
     */
    interface LedgerSource {
        /** The closed slice that starts at {@code sliceStartTick}, or {@code null} until it has closed (or was dropped). */
        LedgerSlice slice(long sliceStartTick);

        /**
         * Delivered water of one model cell over {@code [fromTick, toTick)}; {@code complete} is false for any part
         * the ledger cannot answer yet (that part counts as dry).
         */
        org.realisticworldgen.planet.atmosphere.CellPrecipitation interval(int modelCell, long fromTick, long toTick);

        /** The ordered sum of the day's slices, or {@code null} when the day is not fully covered by retained slices. */
        LedgerDay day(int weatherDay);

        /** The tick through which every slice has closed (a slice boundary). */
        long closedThrough();

        /** The tick through which the ledger has deposited, including the open slice and the run-ahead. */
        long ledgerTick();
    }
}
