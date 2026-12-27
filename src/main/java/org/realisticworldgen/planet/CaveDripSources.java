package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded portfolio of exact modeled cave-ceiling sources. Geometry chooses a possible drop column; loaded-world air,
 * roof, weather, path and impact remain authoritative in the packet observer.
 *
 * <p>Non-Solver seep strength is a dimensionless siting proxy, not transported discharge: local WaterTable recharge,
 * exact roof lithology permeability, cover and cave temperature must all admit liquid seepage. Direct modeled openings
 * carry no seep proxy and can emit only when the loaded world observes rain and sky.</p>
 */
public final class CaveDripSources {
    /** Jointed limestone rock-mass conductivity is the full-strength reference, in metres/day. */
    private static final double CONDUCTIVITY_REF=SolubleBeds.conductivity(Lithology.Unit.LIMESTONE);
    private static final CaveCeilingDrips.Family[] PRIORITY={
        CaveCeilingDrips.Family.RIVER_LAKE,CaveCeilingDrips.Family.RIVER_FALL,
        CaveCeilingDrips.Family.RIVER_HEAD_PIT,CaveCeilingDrips.Family.RIVER_PASSAGE,
        CaveCeilingDrips.Family.MECHANICAL_TALUS,CaveCeilingDrips.Family.MECHANICAL_CREVICE,
        CaveCeilingDrips.Family.HYPOGENE,CaveCeilingDrips.Family.SOLVER
    };
    private record Cell(int x,int y,int z) {}
    /** Chunk-local immutable model authorities plus one lazy touch result per registered family. */
    private static final class Context {
        final PlanetModel model;
        final int minX,minZ;
        final WaterTable table;
        final List<CaveRegistry.System> systems;
        final byte[] touching;

        Context(PlanetModel model,int minX,int minZ) {
            this.model=model;this.minX=minX;this.minZ=minZ;
            table=WaterTable.of(model);
            systems=CaveRegistry.of(model).systems();
            touching=new byte[systems.size()];
        }
        boolean touches(int i) {
            byte known=touching[i];
            if(known==0) {
                boolean value=systems.get(i).touches(minX,minZ);
                touching[i]=(byte)(value?2:1);
                return value;
            }
            return known==2;
        }
    }

    private CaveDripSources() {}

    /** Exact candidates in one aligned chunk, deterministically balanced across the cave families present there. */
    public static List<CaveCeilingDrips.Source> modeled(PlanetModel model,int minX,int minZ,int cap) {
        if(model==null||cap<1||Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)
            throw new IllegalArgumentException("invalid cave drip portfolio query");
        var context=new Context(model,minX,minZ);
        var all=new EnumMap<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>>(CaveCeilingDrips.Family.class);
        var solver=new ArrayList<CaveCeilingDrips.Source>();
        for(var source:CaveCeilingDrips.modeled(CaveEnvironment.of(model),minX,minZ,Math.max(cap,256)))
            if(!laterOwner(context,source))solver.add(source);
        all.put(CaveCeilingDrips.Family.SOLVER,List.copyOf(solver));
        riverFeatures(context,all);
        caveRivers(context,all);
        mechanical(context,all);
        hypogene(context,all);

        // The more specific later river body owns a coincident base-river candidate. Other exact-coordinate duplicates
        // likewise retain the first family in PRIORITY; no one physical roof spends two display slots.
        var retained=new HashMap<Cell,CaveCeilingDrips.Source>();
        for(var family:PRIORITY)for(var source:all.getOrDefault(family,List.of()))
            retained.putIfAbsent(new Cell(source.x(),source.airY(),source.z()),source);
        var byFamily=new EnumMap<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>>(CaveCeilingDrips.Family.class);
        for(var source:retained.values())byFamily.computeIfAbsent(source.family(),k->new ArrayList<>()).add(source);
        for(var entry:byFamily.entrySet())entry.setValue(balanced(entry.getValue()));

        var out=new ArrayList<CaveCeilingDrips.Source>(cap);int round=0;
        while(out.size()<cap) {
            boolean added=false;
            for(var family:PRIORITY) {
                var list=byFamily.getOrDefault(family,List.of());
                if(round<list.size()) {out.add(list.get(round));added=true;if(out.size()==cap)break;}
            }
            if(!added)break;round++;
        }
        return List.copyOf(out);
    }

    private static void riverFeatures(Context context,
                                      Map<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>> out) {
        var model=context.model;int minX=context.minX,minZ=context.minZ;
        var features=RiverCaveFeatures.of(model);if(features.bodiesNear(minX,minZ).isEmpty())return;
        var bounds=features.yBounds(minX,minZ);if(bounds.length==0)return;
        var codes=features.codes(minX,minZ);
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
            int ground=model.column(x,z).top(model.config.seaLevel());
            for(int y=bounds[0];y<=bounds[1];y++) {
                if(codes.at(x,y,z)!=RiverCaveFeatures.Block.AIR||codes.at(x,y+1,z)==RiverCaveFeatures.Block.AIR)continue;
                var body=features.bodyAt(x,y,z);if(body==null)continue;
                var family=switch(body.type()) {
                    case LAKE_CHAMBER->CaveCeilingDrips.Family.RIVER_LAKE;
                    case FALL_SHAFT->CaveCeilingDrips.Family.RIVER_FALL;
                    case HEAD_PIT->CaveCeilingDrips.Family.RIVER_HEAD_PIT;
                };
                var above=codes.at(x,y+1,z);
                boolean roof=above==RiverCaveFeatures.Block.SHELL||above==RiverCaveFeatures.Block.BANK
                    ||above==RiverCaveFeatures.Block.FLOOR;
                boolean opening=above==RiverCaveFeatures.Block.KEEP&&y>=ground-1;
                add(out,source(context,family,body.id(),-1,x,y,z,roof,opening));
            }
        }
    }

    private static void caveRivers(Context context,
                                   Map<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>> out) {
        var model=context.model;int minX=context.minX,minZ=context.minZ;
        var rivers=model.caveRivers();
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
            var column=rivers.column(x,z);if(column==null)continue;
            int ground=model.column(x,z).top(model.config.seaLevel());
            for(int y=column.minY;y<=column.maxY;y++) {
                if(column.at(y)!=CaveRivers.Block.AIR||column.at(y+1)==CaveRivers.Block.AIR)continue;
                var above=column.at(y+1);
                boolean roof=above==CaveRivers.Block.WALL||above==CaveRivers.Block.SEAL||above==CaveRivers.Block.RIM
                    ||above==CaveRivers.Block.GRAVEL||above==CaveRivers.Block.CLAY;
                boolean opening=above==CaveRivers.Block.KEEP&&y>=ground-1;
                add(out,source(context,CaveCeilingDrips.Family.RIVER_PASSAGE,column.courseId,-1,x,y,z,roof,opening));
            }
        }
    }

    private static void mechanical(Context context,
                                   Map<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>> out) {
        var model=context.model;int minX=context.minX,minZ=context.minZ;
        // Asking for all mechanical bodies scans the planet, even for a clear chunk.
        // Use the same exact lazy family gates as the terrain carver before that first build.
        var registry=CaveRegistry.of(model);
        if(!registry.touches(CaveRegistry.Type.TALUS_CAVE,minX,minZ)
                &&!registry.touches(CaveRegistry.Type.CREVICE_CAVE,minX,minZ))return;
        var caves=MechanicalCaves.of(model);
        for(var type:MechanicalCaves.Type.values()) {
            if(!caves.touches(type,minX,minZ))continue;
            var family=type==MechanicalCaves.Type.TALUS?CaveCeilingDrips.Family.MECHANICAL_TALUS
                :CaveCeilingDrips.Family.MECHANICAL_CREVICE;
            for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
                int ground=caves.ground(x,z);int[] spans=caves.hollowSpans(type,x,z);
                for(int i=0;i<spans.length;i+=2) {
                    int airY=spans[i+1];boolean opening=airY>=ground-1;
                    add(out,source(context,family,0,-1,x,airY,z,!opening,opening));
                }
            }
        }
    }

    private static void hypogene(Context context,
                                 Map<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>> out) {
        var model=context.model;int minX=context.minX,minZ=context.minZ;
        var caves=HypogeneCaves.of(model);if(!caves.touches(minX,minZ))return;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
            int[] bounds=caves.bounds(x,z);if(bounds.length==0)continue;
            int ground=model.column(x,z).top(model.config.seaLevel());
            for(int y=bounds[0];y<=bounds[1];y++) {
                if(caves.code(x,y,z)!=HypogeneCaves.Code.AIR||caves.code(x,y+1,z)==HypogeneCaves.Code.AIR)continue;
                var above=caves.code(x,y+1,z);boolean roof=above==HypogeneCaves.Code.HOST;
                boolean opening=above==HypogeneCaves.Code.KEEP&&y>=ground-1;
                add(out,source(context,CaveCeilingDrips.Family.HYPOGENE,0,-1,x,y,z,roof,opening));
            }
        }
    }

    private static CaveCeilingDrips.Source source(Context context,CaveCeilingDrips.Family family,
                                                   long ownerId,int segment,int x,int airY,int z,
                                                   boolean modeledRoof,boolean modeledOpening) {
        if(!modeledRoof&&!modeledOpening)return null;
        var model=context.model;
        var roof=modeledRoof?CaveCeilingDrips.Roof.MODELED_ROOF:CaveCeilingDrips.Roof.MODELED_OPENING;
        var column=model.column(x,z);int ground=column.top(model.config.seaLevel());
        int cell=model.grid.cellAt(x+.5,z+.5);double recharge=cell<0?0:context.table.recharge(cell);
        double temperature=Glaciers.temperature(model,x+.5,z+.5,ground)
            +CaveDecorDials.GEOTHERM*Math.min(CaveDecorDials.GEOTHERM_DEPTH_CAP,Math.max(0,ground-airY));
        Lithology.Unit unit=modeledRoof?model.lithology.profile(x+.5,z+.5).at(airY+1.5):null;
        double conductivity=unit==null?Double.NaN:SolubleBeds.conductivity(unit);
        double seep=0;
        if(modeledRoof) {
            if(recharge<=0||SolubleBeds.confining(unit)||temperature<=Freezing.MOVING_WATER)return null;
            double cover=Math.max(0,ground-airY-1);
            double thin=1-.5*Noise.clamp((cover-CaveDecorDials.COVER_THIN)
                /(CaveDecorDials.COVER_THICK-CaveDecorDials.COVER_THIN),0,1);
            double permeable=Noise.clamp(conductivity/CONDUCTIVITY_REF,0,1);
            seep=Noise.clamp(recharge/CaveDecorDials.RECHARGE_REF,0,1)*permeable*thin;
            if(seep<=0)return null;
        }
        long rank=Noise.mix(model.seed^((long)family.ordinal()*0x9E3779B97F4A7C15L)
            ^((long)x*0x632BE59BD9B4E019L)^((long)airY<<32)^(z&0xffffffffL));
        var source=new CaveCeilingDrips.Source(x,airY,z,family,ownerId,segment,seep,temperature,roof,unit,
            recharge,conductivity,rank);
        return laterOwner(context,source)?null:source;
    }

    /** Reject a source or roof cell changed by any authoritative system later in generation order. */
    private static boolean laterOwner(Context context,CaveCeilingDrips.Source source) {
        CaveRegistry.Type own=switch(source.family()) {
            case RIVER_PASSAGE->CaveRegistry.Type.CAVE_RIVER;
            case RIVER_LAKE,RIVER_FALL,RIVER_HEAD_PIT->CaveRegistry.Type.RIVER_CAVERN;
            case MECHANICAL_TALUS->CaveRegistry.Type.TALUS_CAVE;
            case MECHANICAL_CREVICE->CaveRegistry.Type.CREVICE_CAVE;
            case HYPOGENE->CaveRegistry.Type.HYPOGENE_CAVE;
            case SOLVER->CaveRegistry.Type.SOLVER;
        };
        boolean after=false;
        for(int i=0;i<context.systems.size();i++) {
            var system=context.systems.get(i);
            if(system.type()==own){after=true;continue;}
            if(!after||system.type()==CaveRegistry.Type.BACKGROUND_POROSITY||!context.touches(i))continue;
            if(system.owns(source.x(),source.airY(),source.z())
                    ||system.owns(source.x(),source.airY()+1,source.z()))return true;
        }
        return false;
    }

    private static void add(Map<CaveCeilingDrips.Family,List<CaveCeilingDrips.Source>> out,CaveCeilingDrips.Source source) {
        if(source!=null)out.computeIfAbsent(source.family(),k->new ArrayList<>()).add(source);
    }

    private static List<CaveCeilingDrips.Source> balanced(List<CaveCeilingDrips.Source> input) {
        Comparator<CaveCeilingDrips.Source> rank=(a,b)->Long.compareUnsigned(a.rank(),b.rank());
        var roofs=input.stream().filter(s->s.roof()==CaveCeilingDrips.Roof.MODELED_ROOF).sorted(rank).toList();
        var openings=input.stream().filter(s->s.roof()==CaveCeilingDrips.Roof.MODELED_OPENING).sorted(rank).toList();
        var out=new ArrayList<CaveCeilingDrips.Source>(input.size());int r=0,o=0;
        while(r<roofs.size()||o<openings.size()) {
            if(r<roofs.size())out.add(roofs.get(r++));
            if(o<openings.size())out.add(openings.get(o++));
        }
        return List.copyOf(out);
    }
}
