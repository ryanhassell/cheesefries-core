package org.realisticworldgen.planet;

import java.util.*;

/** Pure conversion of conserved reach storage into discrete, pre-surveyed flood-stage cells.
 *
 * <p>This class does not discover floodplain geometry and never accesses chunks. A caller supplies ordered layers that
 * were proved connected to the authored channel and supported by terrain. Only complete layers become source-water
 * candidates; a partial layer remains represented pending volume, avoiding a one-sided shelf of source blocks.</p> */
public final class SurfaceRiverStage {
    private SurfaceRiverStage() {}
    public static final int MAX_LAYERS=8,MAX_CELLS=32_768;
    public record Cell(int x,int y,int z) implements Comparable<Cell> {
        @Override public int compareTo(Cell o){int c=Integer.compare(y,o.y);if(c==0)c=Integer.compare(z,o.z);return c==0?Integer.compare(x,o.x):c;}
    }
    public record Layer(int surfaceY,List<Cell> cells) {
        public Layer {cells=List.copyOf(cells);if(cells.isEmpty())throw new IllegalArgumentException("empty stage layer");}
    }
    public record Evidence(long reach,double baseVolume,int baseSurfaceY,List<Layer> layers,long geometryFingerprint) {
        public Evidence {
            layers=List.copyOf(layers);
            if(reach<0||!Double.isFinite(baseVolume)||baseVolume<0||layers.size()>MAX_LAYERS)throw new IllegalArgumentException("invalid stage evidence");
            int prior=baseSurfaceY,total=0;var seen=new HashSet<Cell>();
            for(var layer:layers){if(layer==null||layer.surfaceY()!=prior+1)throw new IllegalArgumentException("non-contiguous stage levels");prior=layer.surfaceY();
                for(var cell:layer.cells()){if(cell.y()!=layer.surfaceY()||!seen.add(cell))throw new IllegalArgumentException("invalid staged cell");if(++total>MAX_CELLS)throw new IllegalArgumentException("stage cell cap exceeded");}}
        }
    }
    public record Snapshot(long reach,double routedVolume,double representedVolume,double pendingVolume,int surfaceY,
                           int fullLayers,List<Layer> layers,Set<Cell> sourceCells,long geometryFingerprint) {
        public Snapshot {layers=List.copyOf(layers);sourceCells=Collections.unmodifiableSet(new TreeSet<>(sourceCells));}
    }
    public static Snapshot of(Evidence evidence,double routedVolume) {
        Objects.requireNonNull(evidence);if(!Double.isFinite(routedVolume)||routedVolume<0)throw new IllegalArgumentException("invalid routed volume");
        double excess=Math.max(0,routedVolume-evidence.baseVolume()),represented=evidence.baseVolume();int full=0,surface=evidence.baseSurfaceY();var cells=new TreeSet<Cell>();var layers=new ArrayList<Layer>();
        for(var layer:evidence.layers()) {
            int capacity=layer.cells().size();if(excess+1e-9<capacity)break;
            excess-=capacity;represented+=capacity;surface=layer.surfaceY();full++;layers.add(layer);cells.addAll(layer.cells());
        }
        return new Snapshot(evidence.reach(),routedVolume,Math.min(routedVolume,represented),Math.max(0,routedVolume-represented),surface,full,layers,cells,evidence.geometryFingerprint());
    }
}
