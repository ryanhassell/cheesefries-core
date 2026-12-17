package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * The bear den as a registry system (BEAR-DENS 3.4, BD-11). It is TERMINAL ({@link CaveRegistry#FINAL_ORDER}): it is not in
 * {@link CaveRegistry#systems()}, so no other system's lazy builder ever reaches it, and it answers only through
 * {@link CaveRegistry#system}, {@link CaveRegistry#touches} and {@link CaveRegistry#censusSystems()}.
 *
 * <p>The constructor never calls {@link PlanetModel#bearDens()}: only the methods do, and they may block while the dens are sited (the generator's
 * workers wait on purpose, so a chunk never skips its den because the build is unfinished). A caller on the server thread must not use this
 * class to ask; it reads {@link PlanetModel#bearDensIfBuilt()} instead.</p>
 */
final class BearDenSystem implements CaveRegistry.System {
    private final PlanetModel model;

    BearDenSystem(PlanetModel model) {this.model=java.util.Objects.requireNonNull(model);}

    @Override public CaveRegistry.Type type() {return CaveRegistry.Type.BEAR_DEN;}
    /** Any part of any den reaches the chunk (bounding boxes binned at {@link BearDens#BIN}, then the den's own chunk set). */
    @Override public boolean touches(int minX,int minZ) {return model.bearDens().touches(minX,minZ);}
    /** The deep zones' volume only (the biome claim of BD-12); the ordinary void of a den claims no biome. */
    @Override public boolean claims(int x,int y,int z) {
        for(var den:model.bearDens().in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))
            if(den.code(x,y,z).open()&&den.zone(x,y,z)!=BearDens.Zone.NONE) return true;
        return false;
    }
    /** Every cell the den decides: its void, its bedding, its pools and its rubble (everything but KEEP). */
    @Override public boolean owns(int x,int y,int z) {
        for(var den:model.bearDens().in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))
            if(den.code(x,y,z)!=BearDens.Code.KEEP) return true;
        return false;
    }
    @Override public int[] hollowSpans(int bx,int bz) {
        var in=model.bearDens().in(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
        if(in.isEmpty()) return CaveRegistry.EMPTY;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var den:in) if(bx>=den.minX&&bx<=den.maxX&&bz>=den.minZ&&bz<=den.maxZ) {lo=Math.min(lo,den.minY);hi=Math.max(hi,den.maxY);}
        if(lo>hi) return CaveRegistry.EMPTY;
        return CaveRegistry.spans(lo,hi,y->{
            for(var den:in) {var c=den.code(bx,y,bz);if(c.open()||c==BearDens.Code.WATER) return true;}
            return false;
        });
    }
    @Override public List<CaveRegistry.Body> bodies() {
        var out=new ArrayList<CaveRegistry.Body>();
        for(var den:model.bearDens().dens()) out.add(new CaveRegistry.Body("d"+den.id,den.pathLength,new HashSet<>(den.chunkKeys())));
        return List.copyOf(out);
    }
}
