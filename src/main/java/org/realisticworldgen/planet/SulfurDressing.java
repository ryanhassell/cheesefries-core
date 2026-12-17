package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** R205. What a sulfur field looks like on the ground, decided per column from the field and its vents alone, so every
 *  chunk draws its share of a terrace or a pool the same way its neighbour does.
 *
 *  Dallol's ground, from the salt plain inward:
 *
 *  THE MARGIN. Halite, stained yellow in patches that thin outward, so the field fades into the salt flat around it
 *  rather than stopping at a line.
 *
 *  THE CRUSTS. Inside, yellow sulfur ({@code SULFUR}, vanilla's) with pale gypsum, the calcium sulfate the acid brine
 *  leaves as it dries, in stains of its own size and thickening toward the vents, and old halite showing through in
 *  patches. The field's green is its acid pools' water, not a block.
 *
 *  ACID POOLS. Ponds of hot acid brine a block or two deep, in blobs of a few blocks, densest mid-field and never at
 *  the margin, ringed with sulfur and gypsum; a few bubble from vanilla's potent sulfur on the bed, which lets up its noxious
 *  gas over the water. Where a pool may stand is decided here; whether its water is held is asked of the real ground by
 *  the decoration, so a pool is never carved where the ground beside it falls away.
 *
 *  SALT TERRACES round hot springs: low stepped mounds of salt, each tread a block above the one below it with its edge
 *  wandering round the spring, the treads holding shallow pools behind a solid rim, and a spring at the top whose bed is
 *  potent sulfur, erupting as a geyser where magma lies under it. Every pool on a tread has all four of its neighbours
 *  on a tread at least as high, so the water is held by construction.
 *
 *  FUMAROLES. Small dry chimneys of sulfur a few blocks tall, a dry potent sulfur orifice at the top, with sulfur spikes
 *  round their foot; the client's steam rises from the orifice. */
public final class SulfurDressing {
    private SulfurDressing() {}
    /** The largest vent's footprint radius in blocks, which every field query reaches past. */
    public static final double VENT_MAX=12;
    public enum Kind {TERRACE,CHIMNEY}
    /** A vent: its centre in blocks, footprint radius, treads (a terrace's steps, or a chimney's height), kind, whether a
     *  terrace's spring erupts, and the basin floor's height at the centre, which a terrace steps up from. */
    public record Vent(double x,double z,double radius,int steps,Kind kind,boolean geyser,int level,long seed) {}
    public enum Floor {HALITE,SULFUR,GYPSUM}

    /** A field's vents: one terrace near its centre, where the heat rises, and more terraces and fumaroles scattered
     *  through its inner half, never overlapping and each standing wholly on dry salt flat. */
    static List<Vent> vents(PlanetModel model,int field,double cx,double cz,double radius,long seed) {
        int sea=model.config.seaLevel();var soda=SodaLakes.of(model);
        int wanted=(int)Math.clamp(Math.round(radius/20),2,6);
        var vents=new ArrayList<Vent>();
        for(int attempt=0;attempt<wanted*12&&vents.size()<wanted;attempt++) {
            long s=Noise.mix(seed^0x7E47L^attempt*0x9E3779B97F4A7C15L);
            boolean first=vents.isEmpty();
            double angle=Noise.unit(s^1)*Math.PI*2,r=radius*(first?.2*Noise.unit(s^2):.25+.35*Math.sqrt(Noise.unit(s^2)));
            double x=Math.floor(cx+r*Math.cos(angle))+.5,z=Math.floor(cz+r*Math.sin(angle))+.5;
            Kind kind=first||Noise.unit(s^3)<.5?Kind.TERRACE:Kind.CHIMNEY;
            double size=kind==Kind.TERRACE?Math.min(VENT_MAX,Math.min(radius*.35,6+6*Noise.unit(s^4)+radius/30)):1.6+1.6*Noise.unit(s^4);
            int steps=kind==Kind.TERRACE?(int)Math.clamp(Math.round(size/2.8),2,4):2+(int)(Noise.unit(s^5)*3);
            boolean clear=true;
            for(var v:vents) if(Math.hypot(v.x()-x,v.z()-z)<v.radius()+size+5) clear=false;
            if(!clear) continue;
            // On dry salt flat: the centre, and all but two of a ring of points just outside the footprint, since the salt
            // flat has its own small gaps and a spring may rise at the edge of one.
            int off=0;
            for(int a=0;a<=12&&clear;a++) {
                double rr=a==0?0:size+1.5,qx=x+rr*Math.cos(a*Math.PI/6),qz=z+rr*Math.sin(a*Math.PI/6);
                var q=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!SubBiomes.saltFlat(q,sea)||soda.claims(q,qx,qz)) {if(a==0) clear=false;else off++;}
            }
            if(off>4) clear=false;
            if(!clear) continue;
            int level=model.column((int)Math.floor(x),(int)Math.floor(z)).top(sea);
            vents.add(new Vent(x,z,size,steps,kind,kind==Kind.TERRACE&&Noise.unit(s^6)<.3,level,s));
        }
        return List.copyOf(vents);
    }

    /** The vent whose footprint covers this column, or null. */
    public static Vent vent(SulfurFlats.Field field,int x,int z) {
        for(var v:field.vents()) {
            double reach=v.radius()*1.3+1;
            if(Math.abs(x+.5-v.x())<=reach&&Math.abs(z+.5-v.z())<=reach&&(v.kind()==Kind.TERRACE?tread(v,x,z)>0:chimney(v,x,z)>0)) return v;
        }
        return null;
    }
    /** How far out on its terrace a column stands, as a share of the terrace's wandering outline: the edge of every tread
     *  wanders round the spring with the bearing, and a little with the column, so no tread is a ring. */
    static double reach(Vent v,int x,int z) {
        double dx=x+.5-v.x(),dz=z+.5-v.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double outline=1+.2*Noise.value(v.seed()^0x31L,1.6*cx+5,0,1.6*cz+5)+.1*Noise.value(v.seed()^0x32L,3.3*cz+9,0,3.3*cx+11);
        return r/(v.radius()*outline)+.08*Noise.value(v.seed()^0x33L,x/2.3,0,z/2.3);
    }
    /** A terrace column's tread, 1 at the foot to {@code steps} at the spring, or 0 off the terrace. */
    public static int tread(Vent v,int x,int z) {
        if(v.kind()!=Kind.TERRACE) return 0;
        double t=reach(v,x,z);
        if(t>=1) return 0;
        // Each step's edge wanders on its own, by up to half a tread either way, so treads widen and pinch out round the
        // spring and no two edges run parallel: with one wander for the whole terrace the treads drew concentric rings.
        int k=1;
        for(int j=1;j<v.steps();j++) {
            double edge=1-(double)j/v.steps()+.5/v.steps()*Noise.value(v.seed()^(0x60L+j),x/4.5,0,z/4.5);
            if(t<edge) k++;
        }
        return k;
    }
    /** The model's ground at a column, rounded down: the one height every chunk agrees on. */
    public static int ground(PlanetModel model,int x,int z) {return (int)Math.floor(model.column(x,z).height());}
    /** The top of a terrace column, in blocks: a block over the floor for each tread, measured from the spring's floor
     *  where the ground rises and from the column's own ground where it falls away, so a terrace on a slope drapes down it
     *  in steps rather than standing out of it as a wall. The first render built every tread from the spring's level and
     *  stood a six-block cliff of salt over the ground falling toward a lake. */
    public static int terraceTop(PlanetModel model,Vent v,int x,int z) {
        int k=tread(v,x,z);
        return k==0?Integer.MIN_VALUE:Math.min(v.level(),ground(model,x,z))+k;
    }
    /** The spring's own column at the top of a terrace. */
    public static boolean spring(Vent v,int x,int z) {return (int)Math.floor(v.x())==x&&(int)Math.floor(v.z())==z;}
    /** Water on a tread: held behind the rim, in stretches along it, and only where all four neighbours' terrace tops
     *  ({@link #terraceTop}) stand at least as high, which is what makes the pool hold. The spring always holds its pool. */
    public static boolean terracePool(PlanetModel model,Vent v,int x,int z) {
        int k=tread(v,x,z);
        if(k==0) return false;
        if(!spring(v,x,z)&&rim(v,x,z)) return false;
        if(!(spring(v,x,z)||blob(v.seed()^0x34L,x,z,3.4)>.18)) return false;
        int top=terraceTop(model,v,x,z);
        return terraceTop(model,v,x+1,z)>=top&&terraceTop(model,v,x-1,z)>=top&&terraceTop(model,v,x,z+1)>=top&&terraceTop(model,v,x,z-1)>=top;
    }
    /** A tread's rim: the outer edge of its tread, where the next step down begins within a block and a half. */
    public static boolean rim(Vent v,int x,int z) {
        int k=tread(v,x,z);
        if(k==0) return false;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(tread(v,x+dx,z+dz)<k) return true;
        return false;
    }
    /** A terrace column's top where it holds no water: white halite on every rim and most of each tread, where the spring's
     *  water has dried, stained with sulfur and gypsum on the top tread round the spring and in patches below it. */
    public static Floor treadFloor(Vent v,int x,int z) {
        int k=tread(v,x,z);
        double stain=SubBiomes.patch(v.seed(),x,z,0x7EA1L,4);
        if(k==v.steps()&&!rim(v,x,z)) return stain>-.1?Floor.GYPSUM:Floor.SULFUR;
        if(rim(v,x,z)) return stain>.55?Floor.SULFUR:Floor.HALITE;
        return stain>.4?Floor.SULFUR:stain<-.5?Floor.GYPSUM:Floor.HALITE;
    }
    /** The bed under a tread's pool: gypsum where the brine is freshest, near the spring, halite below. */
    public static Floor treadBed(Vent v,int x,int z) {
        return tread(v,x,z)>=v.steps()-1?Floor.GYPSUM:Floor.HALITE;
    }
    /** A fumarole chimney's height over the ground at a column, or 0 off it. */
    public static int chimney(Vent v,int x,int z) {
        if(v.kind()!=Kind.CHIMNEY) return 0;
        double dx=x+.5-v.x(),dz=z+.5-v.z(),r=Math.hypot(dx,dz)/v.radius();
        r+=.25*Noise.value(v.seed()^0x36L,x/1.9,0,z/1.9);
        if(r>=1) return 0;
        return Math.max(1,(int)Math.round(v.steps()*Math.pow(1-r,1.1)+.3*Noise.value(v.seed()^0x37L,x,0,z)));
    }
    /** The chimney's orifice, the column the steam leaves from. */
    public static boolean orifice(Vent v,int x,int z) {return v.kind()==Kind.CHIMNEY&&(int)Math.floor(v.x())==x&&(int)Math.floor(v.z())==z;}

    /** The crust a column's ground takes, by how far out in the field it stands ({@code t}, {@link SulfurFlats#t}) and
     *  stains of their own sizes. The zones' edges wander so that none is a ring. */
    public static Floor floor(long seed,double t,int x,int z) {
        double tt=t+.12*blob(seed^0x41L,x,z,13);
        double stain=blob(seed^0x42L,x,z,6);
        double pale=blob(seed^0x44L,x,z,9);
        double old=blob(seed^0x46L,x,z,17);
        if(tt>.84) return stain>.1+(tt-.84)*4?Floor.SULFUR:Floor.HALITE;
        if(old<(tt>.45?-.55:-.7)) return Floor.HALITE;
        if(pale>(tt>.45?.32:.12)) return Floor.GYPSUM;
        return Floor.SULFUR;
    }
    /** How deep an acid pool may stand at a column on the field's open ground, 0 for none: blobs of a few blocks,
     *  densest mid-field, none at the margin or the very centre, where the terraces stand. */
    public static int pool(long seed,double t,int x,int z) {
        if(t<.1||t>.8) return 0;
        double score=blob(seed^0x51L,x,z,6.5)-(.55+.55*Math.abs(t-.45));
        return score<=0?0:score>.28?2:1;
    }
    /** A patch field at a feature size in blocks, about -1 to 1: two octaves of value noise, the second on axes turned
     *  forty-five degrees, both read through a warp of a third of the size. Value noise alone is nearly straight between its
     *  lattice points, so its high contours came out as rounded squares: the first plans drew square acid pools and square
     *  windows of salt inside the field, which R168 forbids. */
    static double blob(long seed,int x,int z,double size) {
        double wx=x+size*.35*Noise.value(seed^0x9A1L,x/size,0,z/size),wz=z+size*.35*Noise.value(seed^0x9A2L,x/size,0,z/size);
        double u=(wx+wz)*.7071,v=(wx-wz)*.7071;
        return .75*Noise.value(seed,wx/size,0,wz/size)+.45*Noise.value(seed^0x9A3L,u/(size*.45),0,v/(size*.45));
    }
    /** Within a block of an acid pool: the ring its brine leaves round it, {@link #rimFloor}. */
    public static boolean poolRim(long seed,double t,int x,int z) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if((dx|dz)!=0&&pool(seed,t,x+dx,z+dz)>0) return true;
        return false;
    }
    /** The ring round an acid pool: yellow sulfur the hot brine throws down at its edge, broken by pale gypsum where it has
     *  dried back, so the green water stands in a yellow and white lip rather than in the ground's own mix. */
    public static Floor rimFloor(long seed,int x,int z) {
        return blob(seed^0x48L,x,z,3.5)>.25?Floor.GYPSUM:Floor.SULFUR;
    }
    /** A pool bed holding vanilla potent sulfur, bubbling and letting up its gas: a few in a hundred pool columns. */
    public static boolean bubbling(long seed,int x,int z) {return SubBiomes.roll(seed,x,z,0xB0B1L)<.025;}
    /** Sulfur spikes standing on sulfur ground: thick round a fumarole's foot, rare elsewhere. */
    public static int spike(long seed,boolean nearChimney,int x,int z) {
        double roll=SubBiomes.roll(seed,x,z,0x5B1CEL);
        if(roll<(nearChimney?.12:.004)) return 1+(int)(SubBiomes.roll(seed,x,z,0x5B1CFL)*(nearChimney?2.99:1.5));
        return 0;
    }
}
