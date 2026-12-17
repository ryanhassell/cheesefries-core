package org.realisticworldgen.atlas;

import java.util.*;
import java.util.function.Consumer;

/** Player-made map pins. They live only in the client's own file and are never sent to a server, so they
 *  carry no exploration and cannot reveal terrain; they mark a place, not what is there. */
public final class Waypoints {
    public static final int FORMAT=1, MAX=256, MAX_NAME=32;
    public record Waypoint(String name,String dimension,int x,int z,int color) {
        public Waypoint {
            if(name==null||dimension==null||Math.abs((long)x)>1048576||Math.abs((long)z)>1048576) throw new IllegalArgumentException("Invalid waypoint");
            name=clean(name);dimension=dimension.strip();color|=0xff000000;
            if(name.isEmpty()||!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")) throw new IllegalArgumentException("Invalid waypoint");
        }
    }
    private Waypoints() {}
    static String clean(String name) {
        var text=name.replaceAll("[;\\r\\n\\t\\p{Cntrl}]"," ").strip();
        return text.length()>MAX_NAME?text.substring(0,MAX_NAME):text;
    }
    /** Reads the file's lines. Unreadable lines are skipped and reported, so one bad edit never loses the rest. */
    public static List<Waypoint> parse(List<String> lines,Consumer<String> warning) {
        var result=new ArrayList<Waypoint>();int format=-1;
        for(int number=0;number<lines.size();number++) {
            String line=lines.get(number).strip();
            if(line.isEmpty()||line.startsWith("#")) continue;
            if(line.startsWith("format=")) {
                try {format=Integer.parseInt(line.substring(7).strip());} catch(NumberFormatException e) {format=-2;}
                if(format!=FORMAT) {warning.accept("Waypoint file format "+line.substring(7)+" is not supported; no waypoints were read");return List.of();}
                continue;
            }
            String[] parts=line.split(";",5);
            try {
                if(parts.length!=5) throw new IllegalArgumentException("expected x;z;colour;dimension;name");
                var color=MapStyle.parseColor(parts[2]);if(color.isEmpty()) throw new IllegalArgumentException("bad colour");
                if(result.size()>=MAX) {warning.accept("Waypoint file holds more than "+MAX+"; the rest were ignored");break;}
                result.add(new Waypoint(parts[4],parts[3],Integer.parseInt(parts[0].strip()),Integer.parseInt(parts[1].strip()),color.getAsInt()));
            } catch(IllegalArgumentException e) {warning.accept("Skipped waypoint line "+(number+1)+": "+e.getMessage());}
        }
        if(format==-1&&!result.isEmpty()) warning.accept("Waypoint file has no format line; read as format "+FORMAT);
        return List.copyOf(result);
    }
    public static List<String> format(List<Waypoint> waypoints) {
        var lines=new ArrayList<String>();lines.add("# Realistic Worldgen map waypoints: x;z;colour;dimension;name");lines.add("format="+FORMAT);
        for(var w:waypoints.subList(0,Math.min(MAX,waypoints.size())))
            lines.add(w.x()+";"+w.z()+";"+String.format(Locale.ROOT,"#%06x",w.color()&0xffffff)+";"+w.dimension()+";"+w.name());
        return lines;
    }
    /** The waypoint nearest a position within a radius, or -1. */
    public static int nearest(List<Waypoint> waypoints,String dimension,double x,double z,double radius) {
        int best=-1;double bestDistance=radius*radius;
        for(int i=0;i<waypoints.size();i++) {
            var w=waypoints.get(i);if(!w.dimension().equals(dimension)) continue;
            double d=(w.x()-x)*(w.x()-x)+(w.z()-z)*(w.z()-z);if(d<=bestDistance) {bestDistance=d;best=i;}
        }
        return best;
    }
    /** A file-name-safe key for a world or server identity: never the raw address, which may be private. */
    public static String worldKey(String identity) {
        try {
            var digest=java.security.MessageDigest.getInstance("SHA-256").digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest,0,12);
        } catch(java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
}
