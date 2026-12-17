package org.realisticworldgen.planet;

import java.util.Map;

/**
 * Immutable, complete precipitation input over a half-open server weather-clock interval.
 * Missing cells are invalid: a queried dry cell is present with an explicit zero sample.
 */
public record PrecipitationForcing(long fromTickInclusive,long toTickExclusive,
                                   Map<Integer,CellPrecipitation> cells) {
    public PrecipitationForcing {
        if(cells==null)throw new IllegalArgumentException("precipitation cells required");
        cells=Map.copyOf(cells);
        if(fromTickInclusive<0||toTickExclusive<=fromTickInclusive||cells.isEmpty())
            throw new IllegalArgumentException("invalid precipitation forcing interval");
        for(var entry:cells.entrySet())
            if(entry.getKey()==null||entry.getKey()<0||entry.getValue()==null)
                throw new IllegalArgumentException("invalid precipitation forcing cell");
    }

    /** Fails loudly rather than letting an absent cell silently become dry. */
    public CellPrecipitation cell(int cell) {
        var value=cells.get(cell);
        if(value==null)throw new IllegalArgumentException("cell was not included in precipitation query: "+cell);
        return value;
    }
}
