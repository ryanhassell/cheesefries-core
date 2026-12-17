package org.realisticworldgen.atlas;

import java.util.*;
import java.util.function.Consumer;

/** Everything about the map's look a player may change: palette, individual colours, relief exaggeration,
 *  marker size and which overlays are drawn. Parsed defensively, because it comes from a hand-editable file. */
public record MapStyle(Palette palette,int background,int unexplored,int grid,int coast,int edge,int river,
                       int player,int spawn,int waypoint,int others,double relief,double markerScale,
                       boolean hillshade,boolean coastlines,boolean graticule) {
    /** NATURAL is biome-inspired. COLORBLIND uses the Okabe-Ito categories and single-hue or luminance-monotone
     *  ramps, so every layer stays readable under deuteranopia, protanopia and tritanopia. HIGH_CONTRAST keeps
     *  those ramps and strengthens edges and markers against a black ground. */
    public enum Palette {NATURAL,COLORBLIND,HIGH_CONTRAST}
    public static final String[] COLOR_KEYS={"background","unexplored","grid","coast","edge","river","player","spawn","waypoint","others"};
    public MapStyle {
        if(palette==null||!Double.isFinite(relief)||relief<0||relief>4||!Double.isFinite(markerScale)||markerScale<.5||markerScale>3)
            throw new IllegalArgumentException("Invalid map style");
    }

    public static MapStyle defaults(Palette palette) {
        return switch(palette) {
            case NATURAL -> new MapStyle(palette,0xff0d1c29,0xff344754,0xff243744,0xfff3e3b5,0xffbd9b65,PlanetMapPalette.RIVER,0xff79f7d1,0xffffd580,0xfff08bd8,0xffffffff,1,1,true,true,false);
            case COLORBLIND -> new MapStyle(palette,0xff101820,0xff3d4650,0xff29323b,0xfff0e442,0xffe69f00,0xff56b4e9,0xff009e73,0xfff0e442,0xffcc79a7,0xffffffff,1,1,true,true,false);
            case HIGH_CONTRAST -> new MapStyle(palette,0xff000000,0xff2b2b2b,0xff3a3a3a,0xffffffff,0xffffb000,0xff00c8ff,0xff00ff9c,0xffffff00,0xffff4fd8,0xffffffff,1,1.25,true,true,false);
        };
    }
    public static MapStyle defaults() {return defaults(Palette.NATURAL);}
    public int color(String key) {
        return switch(key) {
            case "background" -> background; case "unexplored" -> unexplored; case "grid" -> grid; case "coast" -> coast;
            case "edge" -> edge; case "river" -> river; case "player" -> player; case "spawn" -> spawn; case "waypoint" -> waypoint;
            case "others" -> others; default -> throw new IllegalArgumentException("Unknown map colour "+key);
        };
    }
    public MapStyle withColor(String key,int value) {
        int[] c={background,unexplored,grid,coast,edge,river,player,spawn,waypoint,others};
        int index=Arrays.asList(COLOR_KEYS).indexOf(key);if(index<0) throw new IllegalArgumentException("Unknown map colour "+key);
        c[index]=0xff000000|value;
        return new MapStyle(palette,c[0],c[1],c[2],c[3],c[4],c[5],c[6],c[7],c[8],c[9],relief,markerScale,hillshade,coastlines,graticule);
    }
    public MapStyle withRelief(double value) {return new MapStyle(palette,background,unexplored,grid,coast,edge,river,player,spawn,waypoint,others,Math.clamp(value,0,4),markerScale,hillshade,coastlines,graticule);}
    public MapStyle withMarkerScale(double value) {return new MapStyle(palette,background,unexplored,grid,coast,edge,river,player,spawn,waypoint,others,relief,Math.clamp(value,.5,3),hillshade,coastlines,graticule);}
    public MapStyle withOverlays(boolean hillshade,boolean coastlines,boolean graticule) {
        return new MapStyle(palette,background,unexplored,grid,coast,edge,river,player,spawn,waypoint,others,relief,markerScale,hillshade,coastlines,graticule);
    }
    /** Reads a style: palette first, then any explicit colour overrides on top of that palette's defaults.
     *  A bad value is reported and replaced by the default rather than failing the whole file. */
    public static MapStyle parse(Properties p,Consumer<String> warning) {
        Palette palette=Palette.NATURAL;
        String name=p.getProperty("palette");
        if(name==null&&Boolean.parseBoolean(p.getProperty("colorblind","false"))) palette=Palette.COLORBLIND;
        else if(name!=null) try {palette=Palette.valueOf(name.trim().toUpperCase(Locale.ROOT));}
        catch(IllegalArgumentException e) {warning.accept("Unknown map palette '"+name+"'; using natural");}
        var style=defaults(palette);
        for(String key:COLOR_KEYS) {
            String value=p.getProperty("color."+key);if(value==null) continue;
            var parsed=parseColor(value);
            if(parsed.isPresent()) style=style.withColor(key,parsed.getAsInt());else warning.accept("Invalid colour for color."+key+": '"+value+"'");
        }
        style=style.withRelief(number(p,"relief",1,0,4,warning)).withMarkerScale(number(p,"marker_scale",style.markerScale,.5,3,warning));
        return style.withOverlays(bool(p,"hillshade",true),bool(p,"coastlines",true),bool(p,"graticule",style.graticule));
    }
    public void store(Properties p) {
        var base=defaults(palette);
        p.setProperty("palette",palette.name().toLowerCase(Locale.ROOT));
        for(String key:COLOR_KEYS) if(color(key)!=base.color(key)) p.setProperty("color."+key,String.format(Locale.ROOT,"#%06x",color(key)&0xffffff));
        p.setProperty("relief",Double.toString(relief));p.setProperty("marker_scale",Double.toString(markerScale));
        p.setProperty("hillshade",Boolean.toString(hillshade));p.setProperty("coastlines",Boolean.toString(coastlines));p.setProperty("graticule",Boolean.toString(graticule));
    }
    public static OptionalInt parseColor(String value) {
        String text=value.trim();if(text.startsWith("#")) text=text.substring(1);else if(text.startsWith("0x")) text=text.substring(2);
        if(!text.matches("[0-9a-fA-F]{6}")) return OptionalInt.empty();
        return OptionalInt.of(0xff000000|Integer.parseInt(text,16));
    }
    static double number(Properties p,String key,double fallback,double min,double max,Consumer<String> warning) {
        String value=p.getProperty(key);if(value==null) return fallback;
        try {double parsed=Double.parseDouble(value.trim());if(Double.isFinite(parsed)) return Math.clamp(parsed,min,max);}
        catch(NumberFormatException ignored) {}
        warning.accept("Invalid number for "+key+": '"+value+"'");return fallback;
    }
    static boolean bool(Properties p,String key,boolean fallback) {
        String value=p.getProperty(key);return value==null?fallback:Boolean.parseBoolean(value.trim());
    }
}
