package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.TreeMap;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Edge;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Graph;
import org.realisticworldgen.planet.CaveRiverStages.Body;
import org.realisticworldgen.planet.CaveRiverStages.Cell;

/** Worker-side reconstruction of the authored spill perimeter. Each outlet can receive
 * water from one deterministic parent only. This grants no authority beyond that lip. */
public final class CaveRiverBackwaterOutlets {
    private static final Comparator<Cell> ORDER=Comparator.comparingInt(Cell::y)
            .thenComparingInt(Cell::x).thenComparingInt(Cell::z);
    private static final int[][] OFFSETS={{-1,0},{1,0},{0,-1},{0,1}};
    private CaveRiverBackwaterOutlets() {}

    public static Graph survey(PlanetModel model,Body body) {
        var rivers=model.caveRivers();
        var roots=new HashSet<Cell>();
        var edges=new ArrayList<Edge>();
        for(var stage:body.stages()) {
            var parents=new TreeMap<Cell,Cell>(ORDER);
            for(var source:stage.cells()) {
                if(source.y()!=stage.level()||!roots.add(source))
                    throw new IllegalArgumentException("ambiguous staged source");
                for(var offset:OFFSETS) {
                    int x=source.x()+offset[0],z=source.z()+offset[1],y=source.y();
                    var column=rivers.column(x,z);
                    if(column==null||column.at(y)!=CaveRivers.Block.AIR||!column.stageOutlet(y))continue;
                    parents.merge(new Cell(x,y,z),source,(a,b)->ORDER.compare(a,b)<=0?a:b);
                }
            }
            if(parents.size()!=stage.spillCells())
                throw new IllegalArgumentException("survey disagrees with sealed spill perimeter");
            parents.forEach((target,parent)->edges.add(new Edge(parent,target)));
        }
        edges.sort(Comparator.comparing(Edge::to,ORDER));
        return new Graph(roots,edges);
    }
}
