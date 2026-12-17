package org.realisticworldgen.surf;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** RL-3. WHERE A RAPID THROWS SPRAY, found in the same {@link SurfField} the foam mesh and the voice read, so the spray
 *  agrees with the white on the water and sees a player's edits without a packet. Pure: built on the surf thread after
 *  {@link SurfField#build}, no level and no client class.
 *
 *  Three kinds. A ROCK emitter is where the flow runs into a standing rock: the water cell upstream of it, at the face
 *  they share. A LIP is the last water of a tread before a riser, at its downstream edge, where the river is quick
 *  enough to leave the surface. A HOLE is the broken water right behind a rock, at its centre. All are only where the
 *  water is moving (a pond, the sea and a pool give none) and at most {@link #MAX} are kept, the strongest first. */
public final class RapidEmitters {
    private RapidEmitters() {}

    public enum Type {ROCK,LIP,HOLE}

    /** Emitters kept: the strongest by {@code base x speed}. */
    public static final int MAX=768;
    /** Water slower than this, in blocks a second, throws nothing. */
    public static final float MIN_SPEED=1.0F;
    /** A rock is faced when the flow runs into it by at least this much (the cosine). */
    public static final float FACING=.3F;
    /** The rock that counts for a ROCK emitter. */
    public static final float ROCK_MIN=.4F;
    /** A LIP needs this Froude number; a HOLE this speed, and lies within this many blocks below a rock. */
    public static final float LIP_FROUDE=.6F,HOLE_SPEED=1.5F,HOLE_BEHIND=2.4F;

    private static final int[] EX={1,-1,0,0},EZ={0,0,1,-1};

    /** One place spray is made. {@code x, z} are the block coordinates of the water cell; {@code px, py, pz} the point
     *  the spray leaves from; {@code flowX, flowZ} the unit flow of the cell; {@code coef} the type's coefficient (see
     *  {@link SprayRules#base}); {@code broken}, {@code speed} and {@code froude} the field's values at this cell;
     *  {@code weight} is {@code base x speed} at the field's own numbers, which is what ranks emitters. */
    public record Emitter(Type type,int x,int z,float px,float py,float pz,float flowX,float flowZ,
                          float coef,float broken,float speed,float froude,float weight) {
        /** The base at a live broken share. */
        public double base(double b) {return SprayRules.base(type,coef,b);}
    }

    /** The emitters of a field, strongest first, at most {@link #MAX}. Empty where nothing in it is running. */
    public static List<Emitter> of(SurfField f) {
        List<Emitter> all=new ArrayList<>();
        int size=f.size;
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;
            if((f.flags[i]&SurfField.WATER)==0||!(f.speed[i]>=MIN_SPEED)) continue;
            float fx=f.flowX[i],fz=f.flowZ[i];
            float len=(float)Math.sqrt(fx*fx+fz*fz);
            if(len<1e-4F) continue;
            fx/=len;fz/=len;
            float speed=f.speed[i],broken=f.broken[i],froude=f.froude[i];
            int wx=f.originX+x,wz=f.originZ+z;
            float cx=wx+.5F,cz=wz+.5F;
            float y=Float.isNaN(f.surface[i])?f.seaLevel+SurfField.WATER_TOP:f.surface[i];
            // ROCK: each 4-neighbour that is rock and that the flow runs into.
            for(int e=0;e<4;e++) {
                int nx=x+EX[e],nz=z+EZ[e];
                if(nx<0||nz<0||nx>=size||nz>=size) continue;
                if(!(f.rock[nz*size+nx]>ROCK_MIN)) continue;
                float facing=fx*EX[e]+fz*EZ[e];
                if(!(facing>FACING)) continue;
                float coef=.9F*facing;
                add(all,new Emitter(Type.ROCK,wx,wz,cx+.5F*EX[e],y,cz+.5F*EZ[e],fx,fz,coef,broken,speed,froude,
                        coef*broken*speed));
            }
            // LIP: the last water of a tread, at its downstream edge.
            if(f.toLip[i]==0&&froude>LIP_FROUDE) {
                float coef=.6F*(float)SprayRules.ramp(froude,.6,1.4);
                add(all,new Emitter(Type.LIP,wx,wz,cx+.5F*fx,y,cz+.5F*fz,fx,fz,coef,broken,speed,froude,coef*speed));
            }
            // HOLE: the broken water just behind a rock.
            if(f.behind[i]<=HOLE_BEHIND&&speed>=HOLE_SPEED) {
                float coef=.35F;
                add(all,new Emitter(Type.HOLE,wx,wz,cx,y,cz,fx,fz,coef,broken,speed,froude,coef*broken*speed));
            }
        }
        all.sort(Comparator.comparingDouble((Emitter e)->-e.weight()).thenComparingInt(Emitter::z)
                .thenComparingInt(Emitter::x).thenComparing(Emitter::type));
        if(all.size()>MAX) return List.copyOf(all.subList(0,MAX));
        return List.copyOf(all);
    }

    private static void add(List<Emitter> all,Emitter e) {
        if(e.weight()>0) all.add(e);
    }
}
