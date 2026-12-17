package org.realisticworldgen.planet;

import java.util.*;
import java.util.function.Consumer;

/** Exact staged-cell listener index. It performs no spatial search and owns no world references. */
public final class CaveRiverBackwaterMutationIndex {
    public interface Registration extends AutoCloseable {void close();}
    private final Map<CaveRiverStages.Cell,List<Consumer<CaveRiverStages.Cell>>> listeners=new HashMap<>();

    public synchronized Registration watch(Collection<CaveRiverStages.Cell> cells,Consumer<CaveRiverStages.Cell> listener){
        Objects.requireNonNull(listener);var exact=Set.copyOf(cells);for(var cell:exact)listeners.computeIfAbsent(cell,k->new ArrayList<>()).add(listener);
        return new Registration(){private boolean open=true;@Override public void close(){synchronized(CaveRiverBackwaterMutationIndex.this){if(!open)return;open=false;for(var cell:exact){var held=listeners.get(cell);if(held==null)continue;held.remove(listener);if(held.isEmpty())listeners.remove(cell);}}}};
    }
    /** Copies callbacks under the lock and invokes them outside it, so a listener may close itself safely. */
    public void changed(CaveRiverStages.Cell cell){List<Consumer<CaveRiverStages.Cell>> found;synchronized(this){var held=listeners.get(cell);if(held==null)return;found=List.copyOf(held);}for(var listener:found)listener.accept(cell);}
    public synchronized int watchedCells(){return listeners.size();}
}
