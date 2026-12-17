package org.realisticworldgen.surf;

public final class SurfFar {
    public final int originX,originZ,size;
    /** Render height of the water's surface, NaN where there is none. */
    public final float[] surface;
    /** Blocks to the nearest land, capped at {@link #OPEN}. */
    public final float[] toLand;
    public final byte[] flags;
    /** Light over the water, as {@link SurfSampler#light} gives it; {@code -1} where there is none to read. */
    public final short[] light;
    /** Past this many blocks from any shore the sea is as open as it gets. */
    public static final float OPEN=48;

    private SurfFar(int originX,int originZ,int size) {
        this.originX=originX;this.originZ=originZ;this.size=size;
        int n=size*size;
        surface=new float[n];toLand=new float[n];flags=new byte[n];light=new short[n];
    }
    public boolean holds(int x,int z) {return x>=originX&&z>=originZ&&x<originX+size&&z<originZ+size;}
    public int index(int x,int z) {return (z-originZ)*size+(x-originX);}
    public boolean open(int i) {return (flags[i]&(SurfField.WATER|SurfField.COVERED|SurfField.UNLOADED))==SurfField.WATER;}

    public static SurfFar build(SurfSampler sampler,int originX,int originZ,int size,SurfField near) {
        var f=new SurfFar(originX,originZ,size);
        int n=size*size;
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x,wx=originX+x,wz=originZ+z;
            if(near!=null&&near.holds(wx,wz)) {
                int j=near.index(wx,wz);
                f.flags[i]=(byte)(near.flags[j]&(SurfField.WATER|SurfField.COVERED|SurfField.UNLOADED));
                f.surface[i]=(near.flags[j]&SurfField.WATER)!=0?near.surface[j]:Float.NaN;
                f.light[i]=near.light[j];
                continue;
            }
            long skim=sampler.skim(wx,wz);
            int top=(int)(skim>>32),bits=(int)skim;
            byte fl=0;
            if((bits&SurfSampler.UNLOADED)!=0) fl|=SurfField.UNLOADED;
            if((bits&SurfSampler.COVERED)!=0) fl|=SurfField.COVERED;
            if(top!=SurfSampler.NONE&&(bits&SurfSampler.UNLOADED)==0) {fl|=SurfField.WATER;f.surface[i]=top+SurfField.WATER_TOP;}
            else f.surface[i]=Float.NaN;
            f.flags[i]=fl;
            f.light[i]=(fl&SurfField.WATER)!=0?(short)sampler.light(wx,wz):-1;
        }
        // Distance to land by a two-pass chamfer. Unloaded ground is neither, as in the coast field, so the edge of the
        // loaded world does not read as a shore.
        final float BIG=1e9F,D=1.41421356F;
        float[] d=f.toLand;
        for(int i=0;i<n;i++) {
            boolean water=(f.flags[i]&SurfField.WATER)!=0,unloaded=(f.flags[i]&SurfField.UNLOADED)!=0;
            d[i]=water||unloaded?BIG:0;
        }
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;float b=d[i];
            if(x>0) b=Math.min(b,d[i-1]+1);
            if(z>0) {b=Math.min(b,d[i-size]+1);if(x>0) b=Math.min(b,d[i-size-1]+D);if(x<size-1) b=Math.min(b,d[i-size+1]+D);}
            d[i]=b;
        }
        for(int z=size-1;z>=0;z--) for(int x=size-1;x>=0;x--) {
            int i=z*size+x;float b=d[i];
            if(x<size-1) b=Math.min(b,d[i+1]+1);
            if(z<size-1) {b=Math.min(b,d[i+size]+1);if(x<size-1) b=Math.min(b,d[i+size+1]+D);if(x>0) b=Math.min(b,d[i+size-1]+D);}
            d[i]=b;
        }
        for(int i=0;i<n;i++) d[i]=Math.min(OPEN,d[i]);
        return f;
    }
}
