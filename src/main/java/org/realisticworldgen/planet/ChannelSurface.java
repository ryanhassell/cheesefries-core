package org.realisticworldgen.planet;

/** The water surface a column sees where more than one reach claims the ground under it.
 *
 *  A reach cuts its bed and stands its water at its own hydraulic grade, and the sampler picks the reach whose
 *  core the column is nearest to. That is an argmin, and an argmin over quantities that DIFFER prints its own
 *  boundary as a cliff — the trap this model has hit repeatedly. It bites hardest near a river mouth, where the
 *  grade falls fastest: a channel eighty metres across on a sixty-four metre cell grid overlaps the core of the
 *  reach below it over most of its length, and the two grades there are several blocks apart. Measured on seed
 *  847 at 2734,-2297: two ADJACENT block columns, both inside a channel core, one carrying a water plane at 67
 *  over a bed at 66.97 and the other a water plane at 63 over a bed at 60.39. A four block wall of water with
 *  air beside it, which is exactly the floating water at river mouths the player reports. 178 such columns of
 *  two blocks or more stood in the sixteen mouth neighbourhoods sampled, the worst of them eight blocks.
 *
 *  Where two cores overlap they are one body of water, so the surface is SHARED rather than chosen: the two
 *  grades are averaged, weighted by how nearly the column ties between them. The result is a continuous
 *  function of position — at the medial axis, where the winner changes, the expression is symmetric in the two
 *  reaches and therefore has the same value whichever of them wins — so its floor steps by one block at a time
 *  instead of by the whole grade difference, and every step is a lip the bank beside it can hold.
 *
 *  It is deliberately inert on a centreline. A column on its own reach's traced line takes that reach's grade
 *  exactly, so the channel's own profile, the confluence grades and every downstream monotonicity invariant are
 *  untouched; the sharing fades in away from the line, where the medial axis between two channels lies. */
public final class ChannelSurface {
    private ChannelSurface() {}
    /** How nearly two reaches must tie, in core widths, before they share a surface. Wide enough that the shared
     *  band spans the whole overlap, which is what keeps the quantised surface stepping one block at a time: a
     *  four block difference spread over a core width of thirty metres changes by a block every seven or eight.
     *  On a channel only a few metres wide the band is narrower than a block and a taller step can still
     *  survive, which is a known and measured limit rather than a guarantee. */
    public static final double BAND=1;
    /** Where the sharing starts, in core widths from the centreline. It only has to stay clear of the
     *  CENTRELINE itself, where the ratio is zero, so that a reach's own traced profile, its confluence grades
     *  and every downstream monotonicity invariant read exactly the grade the solver stored. A tenth of a core
     *  width is ample for that, and starting there covers the medial axes measured between overlapping mouth
     *  reaches, which sit around half a core width out — a ramp that only reached full strength at seven tenths
     *  left those at a tenth of the sharing they needed and the two block walls stood. */
    private static final double INNER=.1,RAMP=.2;
    /** How strongly a reach at {@code rivalRatio} core widths pulls the nearest reach's surface at {@code nearRatio}:
     *  squared tie, faded in from {@link #INNER}. The sampler sums it over every reach it ties with (R407), so the weight
     *  is one definition read by both. */
    public static double weight(double nearRatio,double rivalRatio) {
        double tie=1-Noise.clamp((rivalRatio-nearRatio)/BAND,0,1);
        return tie*tie*Noise.smooth(Noise.clamp((nearRatio-INNER)/RAMP,0,1));
    }
    /** The shared water plane at a column, given the nearest reach's grade and ratio and the next reach's.
     *  Both grades are already quantised to whole blocks; the caller floors the result again. */
    public static double plane(double nearGrade,double nearRatio,double rivalGrade,double rivalRatio) {
        double weight=weight(nearRatio,rivalRatio);
        if(weight<=0||nearGrade==rivalGrade) return nearGrade;
        // Written as an OFFSET from the near grade rather than as (near + w*rival)/(1+w), and the difference is
        // not cosmetic. Both grades arrive already floored to whole blocks, so the commonest case by far is two
        // reaches agreeing exactly — and the average form does not return that agreed value: (98 + w*98)/(1+w)
        // evaluates to 97.99999999999999 for ordinary weights, which the caller's floor turns into a whole
        // block of water. That is how a river came to rise a block across a seam: a column a tenth of a core
        // width off the centreline lost a block its neighbour on the line kept (4579,1247 against 4578,1248 on
        // seed 847, both grades 98). As an offset the identical case returns nearGrade bit for bit, and the
        // blend can never leave the interval between the two grades however the rounding falls.
        //
        // R241: and the offset is ROUNDED to whole blocks rather than left for the caller's floor. Floored, the
        // faintest tie a whole core width out took a block off the near grade: weight .005 against a river five
        // blocks lower is an offset of -.025, and 70 - .025 floors to 69. Where a tributary runs beside the river it
        // joins, that dropped the outer columns of its channel a block under the inner ones, which the grade's own
        // one block step then made a two block wall (seed 847 SMALL, X2200 Z478 beside X2201). Rounded, the shared
        // surface still moves between the two grades a block at a time as the tie tightens, and a tie too faint to
        // move it half a block leaves the near grade as it is.
        return nearGrade+Math.round(weight*(rivalGrade-nearGrade)/(1+weight));
    }
}
