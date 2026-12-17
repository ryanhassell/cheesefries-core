package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.IntFunction;

/** Server-thread planning for cave floods. Only a separate worker can turn a ticket into geometry. */
public final class CaveRiverFloodCoordinator {
    public record Player(int x,int y,int z) {}
    public record Warning(long reach,CaveRiverRoutedReaches.Cell position,long arrival) {}
    public record Flow(long reach,CaveRiverFloodStage.WetCell wet,CaveRiverRoutedReaches.Outlet outlet) {}
    public record Frame(long tick,List<Warning> warnings,List<Flow> flows) {
        public Frame {
            warnings=List.copyOf(warnings);
            flows=List.copyOf(flows);
        }
    }

    private final CaveRiverFloodRuntime runtime;

    public CaveRiverFloodCoordinator(CaveRiverFloodRuntime runtime) {
        this.runtime=java.util.Objects.requireNonNull(runtime);
    }

    /** Request geometry indexed to each occupied chunk. Duplicate positions share one job. */
    public List<CaveRiverFloodRuntime.Ticket> requests(List<Player> players) {
        var tickets=new ArrayList<CaveRiverFloodRuntime.Ticket>();
        for(var p:players)runtime.tryRequestChunk(p.x()&~15,p.z()&~15).ifPresent(tickets::add);
        return List.copyOf(tickets);
    }

    public boolean publish(CaveRiverFloodRuntime.Preparation result,List<Player> players) {
        return runtime.publish(result,r->distance(r.evidence().layers().getFirst().getFirst(),players));
    }

    private static double distance(CaveRiverRoutedReaches.Cell cell,List<Player> players) {
        double nearest=Double.POSITIVE_INFINITY;
        for(var p:players) {
            double x=(double)p.x()-cell.x(),y=(double)p.y()-cell.y(),z=(double)p.z()-cell.z();
            nearest=Math.min(nearest,x*x+y*y+z*z);
        }
        return nearest;
    }

    /** An incomplete weather interval can be retried. Never publish partial effects or advance twice. */
    public Optional<Frame> observe(long tick,List<Player> players,IntFunction<OptionalDouble> rain) {
        var levels=new HashMap<Integer,Double>();
        var onset=new java.util.HashSet<Integer>();
        for(long id:runtime.snapshot().reaches().keySet()) {
            int head=runtime.preparedReach(id).source().headCell();
            if(levels.containsKey(head))continue;
            var value=rain.apply(head);
            if(value.isEmpty())return Optional.empty();
            double level=value.getAsDouble();
            if(CaveRiverFloodJournal.quantize(level)>0&&!runtime.raining(head))onset.add(head);
            levels.put(head,level);
        }
        var snapshot=runtime.observe(tick,levels::get);
        var warnings=new ArrayList<Warning>();
        var flows=new ArrayList<Flow>();
        if(!players.isEmpty())for(var view:snapshot.reaches().values()) {
            var reach=runtime.preparedReach(view.id());
            var evidence=reach.evidence();
            var route=evidence.routing();
            if(onset.contains(route.headCell())&&reach.source().response()>0&&route.lagTicks()>0) {
                CaveRiverRoutedReaches.Cell nearest=null;
                double best=Double.POSITIVE_INFINITY;
                for(var cell:evidence.layers().getFirst()) {
                    double d=distance(cell,players);
                    if(d<best) {best=d;nearest=cell;}
                }
                if(best<=32*32)warnings.add(new Warning(view.id(),nearest,tick+route.lagTicks()));
            }
            if(view.warming())continue;
            for(var wet:view.stage().cells()) {
                if(distance(wet.cell(),players)>32*32)continue;
                var outlet=nearestOutlet(evidence,wet.cell());
                if(outlet!=null)flows.add(new Flow(view.id(),wet,outlet));
            }
        }
        return Optional.of(new Frame(tick,warnings,flows));
    }

    /** Only use surveyed faces at or below the wet layer. The receiver path supplies the push direction. */
    private static CaveRiverRoutedReaches.Outlet nearestOutlet(CaveRiverRoutedReaches.Evidence evidence,
                                                                CaveRiverRoutedReaches.Cell cell) {
        CaveRiverRoutedReaches.Outlet nearest=null;
        double best=Double.POSITIVE_INFINITY;
        for(var layer:evidence.outlets())for(var face:layer) {
            var at=face.upstream();
            if(at.y()>cell.y())continue;
            double dx=(double)cell.x()-at.x(),dz=(double)cell.z()-at.z();
            double d=dx*dx+dz*dz;
            if(d<best) {best=d;nearest=face;}
        }
        return nearest;
    }
}
