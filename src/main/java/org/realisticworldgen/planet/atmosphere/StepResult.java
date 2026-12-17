package org.realisticworldgen.planet.atmosphere;

/**
 * What one atmosphere step produced (ATMOSPHERE-DESIGN 2, 3.9, 5.1, task T19).
 *
 * <ul>
 *   <li>{@code next}: state {@code k + span/100}; for a rejected step it is the state the step was given (a fresh copy,
 *       so the caller may keep it), because a rejected step changes nothing (3.9).</li>
 *   <li>{@code diag}: the diagnosed values the frame publishes (4.3) and the modules' reports; null for a rejected step.</li>
 *   <li>{@code precip}: what the ledger received (2.9); null for a rejected step, whose water never reached it.</li>
 *   <li>{@code closedSlice}: the newest ledger slice this step closed (5.1), or null.</li>
 *   <li>{@code closureError}: the step's relative water-closure error of 2.11,
 *       {@code |(end + delivered) − (start + sources + controller source)| / max(start, end)}. When that is not finite (a
 *       booking or a store went non-finite) it is {@link Double#POSITIVE_INFINITY}, so a broken budget fails every
 *       tolerance check; an exactly closed empty budget reports 0. 0 for a rejected step.</li>
 *   <li>{@code sanitized}: non-finite values replaced by their climatology, and objects dropped, during the step (3.9).</li>
 *   <li>{@code rejected}: true when more than 1% of the atmos cells were non-finite (on input or before the ledger), or a
 *       module failed: the previous state stands. The ledger was not touched, except when a module failed after the ledger
 *       had begun the step ({@link AtmosphereStepper#lastRejectionCommittedLedger()}).</li>
 *   <li>{@code nudgeMm} (task T29m): the vapour relaxation {@code N} of 2.5 per atmos cell, signed, mm over the cell, in
 *       grid order: exactly the amounts booked as {@link WaterBudget.Term#NUDGE}, so {@code Σ nudgeMm[i]·area} in index
 *       order is the step's nudge booking. The soak's nudge share of criterion 2 ({@code Σ|N| / ΣP} over land) reads it.
 *       Null for a rejected step, and from the seven-argument constructor.</li>
 * </ul>
 *
 * <p>Plain data with no validation; nothing here throws on a value. The arrays are the step's own; callers must not write
 * to them.
 */
public record StepResult(AtmosState next, AtmosDiagnostics diag, PrecipStep precip, LedgerSlice closedSlice,
                         double closureError, int sanitized, boolean rejected, double[] nudgeMm) {

    /** A result without the per-cell nudge ({@code nudgeMm} null): the form every caller before T29m used. */
    public StepResult(AtmosState next, AtmosDiagnostics diag, PrecipStep precip, LedgerSlice closedSlice,
                      double closureError, int sanitized, boolean rejected) {
        this(next, diag, precip, closedSlice, closureError, sanitized, rejected, null);
    }
}
