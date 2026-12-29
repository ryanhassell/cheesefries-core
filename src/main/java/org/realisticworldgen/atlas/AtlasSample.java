package org.realisticworldgen.atlas;

import java.io.*;

/** A measured, visited chunk. It contains no seed or means of reconstructing unseen terrain.
 *
 *  The server records WATER and SNOW (snow or ice) at
 *  its sampled surface, DEPTH_KNOWN once a player has been underwater there, RIVER and LAKE when standing water
 *  above sea level was seen in the chunk. WATERFALL is added at delivery for a mapped river fall in the surveyed
 *  footprint, so older surveys benefit without rewriting their files. Province and boundary classify the same
 *  visited location and are stripped from public packets exactly like the climate fields. */
public record AtlasSample(int chunkX,int chunkZ,int height,int floor,int color,int biomeColor,String biome,
                          float temperature,float precipitation,float age,float uplift,float flow,
                          int basin,int plate,int sediment,float currentX,float currentZ,int province,int boundary,int flags) {
    public static final int WATER=1, SNOW=2, DEPTH_KNOWN=4, RIVER=8, LAKE=16, WATERFALL=32, FLAG_MASK=63;
    /** Serialized layout. Version 1 lacked province, boundary and the RIVER/LAKE flags; it is still readable so
     *  that tiles written before them migrate instead of being discarded. */
    public static final int WIRE_V1=1, WIRE_V2=2;
    /** Bounds the wire format, not the terrain. These are deliberately wider than any planet's own range:
     *  the constructor throws, it is reached from the server tick when a player is observed and from the
     *  client's packet decoder, and a summit taller than a hardcoded literal would therefore crash a tick or
     *  drop a connection rather than draw a map tile. The wire field is a short, so this stays well inside it. */
    public static final int MIN_Y=-2032,MAX_Y=2031;
    public AtlasSample {
        if(Math.abs((long)chunkX)>65536||Math.abs((long)chunkZ)>65536||height<MIN_Y||height>MAX_Y||floor<MIN_Y||floor>MAX_Y||
                !validBiome(biome)||flags<0||flags>FLAG_MASK||province<-1||province>15||boundary<-1||boundary>7)
            throw new IllegalArgumentException("Invalid atlas sample");
        if(!Float.isFinite(temperature)||!Float.isFinite(precipitation)||!Float.isFinite(age)||!Float.isFinite(uplift)||
                !Float.isFinite(flow)||!Float.isFinite(currentX)||!Float.isFinite(currentZ))
            throw new IllegalArgumentException("Non-finite atlas field");
    }

    // Public filtering and packet decoding both construct a sample per cell. Check the same
    // ASCII namespace:path grammar without allocating a regex matcher for every sample.
    private static boolean validBiome(String id) {
        if(id.length()>128) return false;
        boolean path=false;
        for(int i=0;i<id.length();i++) {
            char c=id.charAt(i);
            if(c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'||c=='.'||c=='-'||path&&c=='/') continue;
            if(c!=':'||path||i==0||i==id.length()-1) return false;
            path=true;
        }
        return path;
    }

    /** A sample with no geology or boundary classification, as every version-1 observation was. */
    public AtlasSample(int chunkX,int chunkZ,int height,int floor,int color,int biomeColor,String biome,
                       float temperature,float precipitation,float age,float uplift,float flow,
                       int basin,int plate,int sediment,float currentX,float currentZ,int flags) {
        this(chunkX,chunkZ,height,floor,color,biomeColor,biome,temperature,precipitation,age,uplift,flow,basin,plate,sediment,currentX,currentZ,-1,-1,flags);
    }
    public AtlasSample publicView() {
        return new AtlasSample(chunkX,chunkZ,height,(flags&DEPTH_KNOWN)!=0?floor:height,color,biomeColor,biome,
                0,0,0,0,0,0,0,0,0,0,-1,-1,flags);
    }
    public AtlasSample retainKnownDepth(AtlasSample previous) {
        if((flags&WATER)!=0&&(flags&DEPTH_KNOWN)==0&&previous!=null&&(previous.flags&DEPTH_KNOWN)!=0)
            return new AtlasSample(chunkX,chunkZ,height,previous.floor,color,biomeColor,biome,temperature,precipitation,age,uplift,flow,
                    basin,plate,sediment,currentX,currentZ,province,boundary,flags|DEPTH_KNOWN);
        return this;
    }
    public AtlasSample withBiomeColor(int tint) {
        return new AtlasSample(chunkX,chunkZ,height,floor,color,tint,biome,temperature,precipitation,age,uplift,flow,basin,plate,sediment,currentX,currentZ,province,boundary,flags);
    }
    public AtlasSample withWaterfall() {
        if(has(WATERFALL)) return this;
        return new AtlasSample(chunkX,chunkZ,height,floor,color,biomeColor,biome,temperature,precipitation,age,uplift,flow,
                basin,plate,sediment,currentX,currentZ,province,boundary,flags|WATERFALL);
    }
    public boolean has(int flag) {return (flags&flag)!=0;}
    /** Always the current layout: {@link #WIRE_V2}. */
    public void write(DataOutput out) throws IOException {
        writeCommon(out);out.writeByte(province);out.writeByte(boundary);out.writeByte(flags);
    }
    /** The retired layout, kept so tests and tools can produce genuine version-1 files to migrate. */
    public void writeV1(DataOutput out) throws IOException {
        if(flags>7) throw new IOException("Version 1 cannot store river, lake or waterfall flags");
        writeCommon(out);out.writeByte(flags);
    }
    private void writeCommon(DataOutput out) throws IOException {
        out.writeInt(chunkX);out.writeInt(chunkZ);out.writeShort(height);out.writeShort(floor);
        out.writeInt(color);out.writeInt(biomeColor);out.writeUTF(biome);
        out.writeFloat(temperature);out.writeFloat(precipitation);out.writeFloat(age);out.writeFloat(uplift);out.writeFloat(flow);
        out.writeInt(basin);out.writeInt(plate);out.writeInt(sediment);out.writeFloat(currentX);out.writeFloat(currentZ);
    }
    public static AtlasSample read(DataInput in) throws IOException {return read(in,WIRE_V2);}
    public static AtlasSample read(DataInput in,int version) throws IOException {
        if(version!=WIRE_V1&&version!=WIRE_V2) throw new IOException("Unsupported atlas sample version "+version);
        try {
            int x=in.readInt(),z=in.readInt(),height=in.readShort(),floor=in.readShort(),color=in.readInt(),tint=in.readInt();String biome=in.readUTF();
            float temperature=in.readFloat(),precipitation=in.readFloat(),age=in.readFloat(),uplift=in.readFloat(),flow=in.readFloat();
            int basin=in.readInt(),plate=in.readInt(),sediment=in.readInt();float cx=in.readFloat(),cz=in.readFloat();
            int province=-1,boundary=-1;
            if(version==WIRE_V2) {province=in.readByte();boundary=in.readByte();}
            int flags=in.readUnsignedByte();
            if(version==WIRE_V1&&flags>7) throw new IOException("Version 1 sample carries undefined flags");
            return new AtlasSample(x,z,height,floor,color,tint,biome,temperature,precipitation,age,uplift,flow,basin,plate,sediment,cx,cz,province,boundary,flags);
        } catch(IllegalArgumentException e) {throw new IOException("Invalid atlas sample",e);}
    }
}
