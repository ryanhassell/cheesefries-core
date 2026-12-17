package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.PlanetProgress;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Volcanoes;

public final class PlanetMapPalette {
    private PlanetMapPalette() {}
    /** What a map cell is. Every colour on the map is one of these (ground) or a sea ramp. */
    public enum Kind {
        // climate ground, the picture's own colours
        SNOW(0xe8f0f4),GLACIER(0xc2dcec),TUNDRA(0xb9c4a8),TAIGA(0x4f7a5a),FOREST(0x4c8a45),PLAINS(0x93b85a),
        STEPPE(0xb7ba6c),SAVANNA(0xc2b04e),DESERT(0xdcc38a),JUNGLE(0x2a7a3a),
        // told apart by what the ground is
        DUNES(0xeccb7c),SALT_FLAT(0xf4f1e8),BADLANDS(0xb4553a),WETLAND(0x3f8a62),BOG(0x5b6340),
        ALPINE_ROCK(0x9a948a),BEACH(0xebdba8),
        // volcanoes
        VOLCANO_CONE(0x4b4c52),CALDERA(0x35303a),LAVA_FLOW(0x141114),ASH(0x77777d),VENT_GLOW(0xff5a1e),
        /** A cone under snow: still a volcano from a whole planet away, not just more white. */
        SNOW_CONE(0xa9b6c0),
        // water on land
        RIVER(0x4682c8),LAKE(0x3a73be);
        public final int color;
        Kind(int rgb) {color=0xff000000|rgb;}
        /** Whether the elevation tone is laid on it. Volcanic ground is left as it is, so a cone stays as dark as a cone. */
        public boolean toned() {return ordinal()<=BEACH.ordinal();}
    }
    public static final int RIVER=Kind.RIVER.color,LAKE=Kind.LAKE.color;
    /** The fresh-water blue as a line, for river lines drawn over the cells of the planet map. */
    public static int river() {return RIVER;}

    /** The five kinds of volcanic ground, as the planet model's volcanoes put them on a cell. */
    public enum Volcano {NONE,CONE,CALDERA,ASH,LAVA,VENT}
    /** Everything the colour of one cell is chosen from. {@code above} is metres over the sea (zero or less is sea);
     *  {@code sediment} an index into {@link Sediment}; {@code province} an index into {@link Geology.Province} or -1. */
    public record Terrain(double above,double temperature,double moisture,int sediment,int boundary,int province,
                          Volcano volcano,boolean river,boolean lake) {
        public Terrain(double above,double temperature,double moisture) {this(above,temperature,moisture,0,-1,-1,Volcano.NONE,false,false);}
        public Terrain withVolcano(Volcano v) {return new Terrain(above,temperature,moisture,sediment,boundary,province,v,river,lake);}
        public Terrain withSediment(Sediment s) {return new Terrain(above,temperature,moisture,s.ordinal(),boundary,province,volcano,river,lake);}
        public Terrain withProvince(Geology.Province p) {return new Terrain(above,temperature,moisture,sediment,boundary,p.ordinal(),volcano,river,lake);}
        public Terrain withWater(boolean river,boolean lake) {return new Terrain(above,temperature,moisture,sediment,boundary,province,volcano,river,lake);}
    }

    /** What a land cell is. Volcanic ground wins over everything but fresh water, so it can be seen from a whole planet away. */
    public static Kind kind(Terrain t) {
        double above=t.above(),warm=t.temperature(),wet=t.moisture();
        if(t.volcano()==Volcano.VENT) return Kind.VENT_GLOW;
        if(t.river()) return Kind.RIVER;
        if(t.lake()) return Kind.LAKE;
        boolean frozen=warm<-.55;
        switch(t.volcano()) {
            case CALDERA -> {return Kind.CALDERA;}
            case LAVA -> {return Kind.LAVA_FLOW;}
            case ASH -> {return frozen?Kind.SNOW_CONE:Kind.ASH;}
            case CONE -> {return frozen?Kind.SNOW_CONE:Kind.VOLCANO_CONE;}
            default -> {}
        }
        if(frozen) return warm<-.7||above>150?Kind.GLACIER:Kind.SNOW;
        boolean sandy=t.sediment()==Sediment.SAND.ordinal()||t.sediment()==Sediment.GRAVEL.ordinal();
        if(above<4&&sandy&&warm>-.4) return Kind.BEACH;
        if(t.sediment()==Sediment.EVAPORITE.ordinal()&&wet<.45) return Kind.SALT_FLAT;
        if(t.sediment()==Sediment.ORGANIC.ordinal()&&above<60) return warm>.35?Kind.WETLAND:Kind.BOG;
        if(above>330+120*Math.max(0,warm)) return above>560+120*Math.max(0,warm)&&warm<.2?Kind.SNOW:Kind.ALPINE_ROCK;
        PlanetProgress.Ground ground=PlanetProgress.land(warm,wet);
        if(ground==PlanetProgress.Ground.DESERT) {
            if(t.sediment()==Sediment.SAND.ordinal()) return Kind.DUNES;
            return redRock(t)?Kind.BADLANDS:Kind.DESERT;
        }
        if(wet<.3&&warm>-.18&&redRock(t)&&above>30) return Kind.BADLANDS;
        return switch(ground) {
            case SNOW -> Kind.SNOW;case TUNDRA -> Kind.TUNDRA;case TAIGA -> Kind.TAIGA;case FOREST -> Kind.FOREST;
            case PLAINS -> wet<.32?Kind.STEPPE:Kind.PLAINS;case SAVANNA -> Kind.SAVANNA;case JUNGLE -> Kind.JUNGLE;
            default -> Kind.PLAINS;
        };
    }
    /** Red rock: weathered clay and the layered sandstone and sedimentary country dry climates carve into canyons. */
    private static boolean redRock(Terrain t) {
        if(t.sediment()==Sediment.CLAY.ordinal()) return true;
        return t.province()==Geology.Province.SANDSTONE.ordinal()||t.province()==Geology.Province.SEDIMENTARY.ordinal();
    }

    /** The picture's sea: dark and deep, lighter over the shelf. Warm shallows are reef; frozen water is pack ice. */
    public static int ocean(double depth,double temperature) {
        double d=Math.min(1,Math.max(0,depth)/60);
        int base=rgb((int)(40-20*d),(int)(90-40*d),(int)(150-50*d));
        if(temperature<-.6) return MapRaster.mix(base,0xffc4d8e6,.6);
        if(temperature>.45&&depth<10) return MapRaster.mix(base,0xff35b8b0,.7*(1-depth/10));
        return base;
    }
    /** The ground colour of a land cell: its kind's colour, and the picture's gentle brightening with height. */
    public static int land(Terrain t) {
        var k=kind(t);
        if(!k.toned()) return k.color;
        double shade=.8+Math.min(.35,Math.max(0,t.above())/400);
        return MapRaster.shade(k.color,shade);
    }
    /** The colour of any cell, sea or land. */
    public static int color(Terrain t) {
        return t.above()<=0?ocean(-t.above(),t.temperature()):land(t);
    }
    private static int rgb(int r,int g,int b) {return 0xff000000|r<<16|g<<8|b;}

    // ---- spawn start markers

    /** The vanilla map's own colours for the three kinds of start: the green of an item frame, the yellow of a banner and the red of a marker. */
    public static int tier(PlanetProgress.SpawnDifficulty difficulty) {
        return switch(difficulty) {case EASY -> 0xff00ff4c;case MODERATE -> 0xffffd21a;case CHALLENGING -> 0xffff2119;};
    }

    // ---- volcanoes, read from the model's own edifices

    /** Volcanic ground at a block position, from the volcanoes the plates built. A vent or cone smaller than the cell is still
     *  marked on the cell it stands in ({@code half} is half the cell's width in blocks). */
    public static Volcano volcano(Volcanoes volcanoes,int face,double blockX,double blockZ,double half) {
        if(volcanoes==null) return Volcano.NONE;
        var place=volcanoes.place(blockX,blockZ);
        if(place!=null) return of(place.edifice(),place.part());
        for(var e:volcanoes.edifices()) {
            if(!e.major()||e.face()!=face) continue;
            if(Math.abs(e.x()-blockX)>half||Math.abs(e.z()-blockZ)>half||e.youth()<.15) continue;
            if(e.kind()==Volcanoes.Kind.CALDERA) return Volcano.CALDERA;
            return e.youth()>=.85||e.summit()==Volcanoes.LAVA_LAKE?Volcano.VENT:Volcano.CONE;
        }
        return Volcano.NONE;
    }
    /** The colour class of one part of one edifice. Extinct, long-forested flanks keep their vegetation: an old cone is green to its summit. */
    static Volcano of(Volcanoes.Edifice e,Volcanoes.Part part) {
        double youth=e.youth();
        boolean erupting=youth>=.85||e.summit()==Volcanoes.LAVA_LAKE;
        return switch(part) {
            case CRATER -> erupting&&e.kind()!=Volcanoes.Kind.MAAR?Volcano.VENT:Volcano.CALDERA;
            case CALDERA_FLOOR,CALDERA_WALL -> Volcano.CALDERA;
            case LOBE -> youth>.35?Volcano.LAVA:Volcano.CONE;
            case FIELD -> youth>.2?Volcano.LAVA:Volcano.CONE;
            case CONE -> Volcano.CONE;
            case SUMMIT -> youth<.15?Volcano.NONE:Volcano.CONE;
            case FLANK -> youth<.15?Volcano.NONE:Volcano.CONE;
            case APRON -> youth<.15?Volcano.NONE:youth>.6&&e.silica()<.5?Volcano.LAVA:Volcano.ASH;
        };
    }
}
