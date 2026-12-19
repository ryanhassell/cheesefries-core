package org.realisticworldgen.planet;

import java.util.*;

/** RIVER-GOLD 8.1 (RG-11): the places {@code /planet locate placer_gold} sends a player to, and the sites the world smoke visits. A thin
 *  wrapper over {@link GoldRivers}: the walk already covers only river cells whose gold strength is at least {@link GoldRivers#P_RICH}
 *  ({@code .30}); of every such cell the best-scoring column with water above its bed ({@code R_coarse * K}) is kept, and only when its coarse
 *  richness reaches {@link #R_MIN} ({@code .35}). Cost: the walk's O(river cells); there is no block lattice. Pure in the model: the
 *  list is in ascending cell order, then t, then offset, the same on any run. */
public final class GoldPlacerSites {
    private GoldPlacerSites() {}
    /** A site is worth a visit from this coarse richness up (RIVER-GOLD 8.1). */
    public static final double R_MIN=.35;

    /** The best column of each qualifying river cell, in ascending cell order. */
    public static List<GoldRivers.Site> of(PlanetModel model) {
        var best=new TreeMap<Integer,GoldRivers.Site>();
        for(var s:GoldRivers.of(model).sites()) {
            if(s.reading().rCoarse()<R_MIN) continue;
            var old=best.get(s.cell());
            if(old!=null&&s.score()<=old.score()) continue;
            // A placer reading can describe a dry bank near the waterline.
            // A locate destination needs at least one actual water block.
            var column=model.column(s.x(),s.z());
            if(Double.isFinite(column.water())&&Math.floor(column.water())>column.top(model.config.seaLevel()))
                best.put(s.cell(),s);
        }
        return Collections.unmodifiableList(new ArrayList<>(best.values()));
    }
}
