package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * A continuous, quasistatic water surface over the exact cells accepted by {@link CaveRiverRoutedReaches}.
 *
 * <p>This is not a travelling wave or a choice of a few cells at the front. Storage fills every cell in one connected
 * horizontal layer to the same fractional depth; every lower layer is full. The routed reservoir remains the authority
 * for storage. Consumers should use {@link Snapshot#representedVolume()} for conservation rather than summing repeated
 * floating-point copies of a layer depth.</p>
 */
public final class CaveRiverFloodStage {
    private CaveRiverFloodStage() {}

    /** One exact source cell and its uniform water depth, from zero (excluded from snapshots) through one block. */
    public record WetCell(CaveRiverRoutedReaches.Cell cell,double depth) {
        public WetCell {
            if(cell==null||!Double.isFinite(depth)||depth<=0||depth>1)
                throw new IllegalArgumentException("invalid staged cell depth");
        }
    }

    /**
     * One projected reservoir state. {@code surfaceY} is the continuous top of the water: the baseline control water
     * occupies its own block, so an empty event reservoir starts at {@code baseY + 1}.
     */
    public record Snapshot(double representedVolume,int capacity,double surfaceY,int fullLayers,int partialLayer,
                           List<WetCell> cells) {
        public Snapshot {
            cells=List.copyOf(cells);
            if(!Double.isFinite(representedVolume)||!Double.isFinite(surfaceY)
                    ||representedVolume<0||representedVolume>capacity||capacity<=0||fullLayers<0||partialLayer< -1)
                throw new IllegalArgumentException("invalid flood stage snapshot");
        }
        public double depthAt(int x,int y,int z) {
            for(var wet:cells)if(wet.cell.x()==x&&wet.cell.y()==y&&wet.cell.z()==z)return wet.depth;
            return 0;
        }
    }

    /** Projects the state over an accepted routed reach. */
    public static Snapshot of(CaveRiverRoutedReaches.Evidence evidence,CaveRiverFloodRouting.State state) {
        if(evidence==null)throw new IllegalArgumentException("missing routed evidence");
        return of(evidence.control().y(),evidence.layers(),state);
    }

    /** Package-private geometry form for focused contracts. Runtime callers must use accepted routed evidence. */
    static Snapshot of(int baseY,List<List<CaveRiverRoutedReaches.Cell>> source,CaveRiverFloodRouting.State state) {
        if(source==null||source.isEmpty()||state==null)throw new IllegalArgumentException("missing flood layers");
        var layers=new ArrayList<List<CaveRiverRoutedReaches.Cell>>(source.size());var unique=new HashSet<CaveRiverRoutedReaches.Cell>();
        int capacity=0;
        for(int i=0;i<source.size();i++) {
            var layer=List.copyOf(source.get(i));if(layer.isEmpty())throw new IllegalArgumentException("empty flood layer");
            int expectedY=baseY+i+1;
            for(var cell:layer)if(cell==null||cell.y()!=expectedY||!unique.add(cell))
                throw new IllegalArgumentException("invalid or duplicate flood layer cell");
            layers.add(layer);capacity=Math.addExact(capacity,layer.size());
        }
        double storage=state.storage();if(storage>capacity)throw new IllegalArgumentException("storage exceeds staged capacity");
        double remaining=storage;int full=0,partial=-1;double fraction=0;var wet=new ArrayList<WetCell>();
        for(int i=0;i<layers.size();i++) {
            var layer=layers.get(i);
            if(remaining>=layer.size()) {
                for(var cell:layer)wet.add(new WetCell(cell,1));
                remaining-=layer.size();full++;continue;
            }
            if(remaining>0) {
                partial=i;fraction=remaining/layer.size();
                for(var cell:layer)wet.add(new WetCell(cell,fraction));
                remaining=0;
            }
            break;
        }
        double surfaceY=baseY+1+full+(partial>=0?fraction:0);
        return new Snapshot(storage,capacity,surfaceY,full,partial,List.copyOf(wet));
    }
}
