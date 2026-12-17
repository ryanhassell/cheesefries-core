package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** Deterministic allocation of the finite displaced soil and bulked rock to a collapse's supported fill. */
public final class LostWorldSediment {
    public record Cell(int x,int y,int z,boolean forest,LostWorlds.RemovedSource source) {}
    private LostWorldSediment() {}

    public static List<Cell> allocate(LostWorlds.Body body) {
        var soil=body.removedSources.stream().filter(s->s.kind()==LostWorlds.SourceKind.SOIL).toList();
        var rock=body.removedSources.stream().filter(s->s.kind()==LostWorlds.SourceKind.ROCK).toList();
        var fill=new ArrayList<>(body.cells().stream()
                .filter(c->c.block()==LostWorlds.Block.RUBBLE||c.block()==LostWorlds.Block.FOREST_FLOOR).toList());
        if(fill.size()!=body.rubbleBlocks||body.forest.size()>soil.size())throw new IllegalStateException("collapse source budget differs from fill");
        var tops=new HashMap<Long,Integer>();
        for(var cell:fill)tops.merge(column(cell.x(),cell.z()),cell.y(),Math::max);
        // Forest sites receive actual displaced soil first. Remaining soil settles over the highest exposed fill.
        fill.sort(Comparator.<LostWorlds.Cell>comparingInt(c->c.block()==LostWorlds.Block.FOREST_FLOOR?0:
                        c.y()==tops.get(column(c.x(),c.z()))?1:2)
                .thenComparing(Comparator.comparingInt(LostWorlds.Cell::y).reversed())
                .thenComparingInt(LostWorlds.Cell::x).thenComparingInt(LostWorlds.Cell::z));
        int rockVolume=fill.size()-soil.size();
        if(rockVolume!=(int)Math.ceil(rock.size()*LostWorlds.BULKING))throw new IllegalStateException("incorrect rock bulking volume");
        var placed=new ArrayList<Cell>();
        for(int i=0;i<fill.size();i++) {
            var at=fill.get(i);
            var source=i<soil.size()?soil.get(i):rock.get((int)((long)(i-soil.size())*rock.size()/rockVolume));
            placed.add(new Cell(at.x(),at.y(),at.z(),at.block()==LostWorlds.Block.FOREST_FLOOR,source));
        }
        placed.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z).thenComparingInt(Cell::y));
        return List.copyOf(placed);
    }
    private static long column(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
