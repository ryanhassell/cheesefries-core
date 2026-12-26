package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.PlanetProgress;
import org.realisticworldgen.planet.Sediment;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** R476. What is at one place, in words, and the card that says it. Asked for from play: "if i click a place it should
 *  bring a modal up with a description of it. any place."
 *
 *  ONE DESCRIPTION, TWO SOURCES. The creation globe reads the planet model's coarse fields through
 *  {@link PlanetProgress.Site}; the in-game map reads a surveyed chunk through {@link AtlasSample}. Both build this same
 *  record and both draw it with the same card, so a place reads the same wherever it is clicked. Pure: no Minecraft
 *  types, no state.
 *
 *  WHAT IT COSTS. Nothing is generated and nothing is sampled: a Site is one grid lookup and a handful of array reads,
 *  and a sample is already in hand on the client. Building a description is a few dozen string concatenations, done once
 *  when the place is clicked and never per frame. Neither screen's frame loop touches it.
 *
 *  WORDS. Row labels are English here, as the stage titles and difficulty labels already are; the one name a player
 *  really reads -- the ground or the biome -- is handed in already translated by the caller. */
public record PlaceDescription(String title,String where,List<Row> rows,String note) {
    /** One line of the card. A null or blank value is not drawn. */
    public record Row(String label,String value,int color) {}
    private static final int STRONG=0xffe8f0f2,WATER=0xff7cc6e8,LAND=0xff9ccf8b,COLD=0xff9fc6e8,HOT=0xffe8b07c,ROCK=0xffcbb794;

    // ---------------------------------------------------------------- what is there

    /** A place on the creation globe, from the planet model's own coarse fields. */
    public static PlaceDescription of(PlanetProgress.Site site,String groundName,int cellBlocks) {
        var rows=new ArrayList<Row>();
        rows.add(new Row("Ground",site.water()
                ?group(site.elevation())+" m below sea"
                :sign(site.elevation())+" m above sea",site.water()?WATER:LAND));
        rows.add(new Row("Climate",warmth(site.temperature())+", "+wetness(site.moisture()),site.temperature()<0?COLD:HOT));
        rows.add(new Row("Water",switch(site.ground()) {
            case RIVER -> "a river runs through here";
            case LAKE -> "a lake stands here";
            case DEEP_OCEAN,OCEAN -> "open sea";
            case FROZEN_OCEAN -> "open sea, frozen over";
            default -> "no standing water in this cell";
        },WATER));
        if(site.sediment()>=0&&site.sediment()<Sediment.values().length)
            rows.add(new Row("Surface",pretty(Sediment.values()[site.sediment()].name()),ROCK));
        if(site.plate()>=0) rows.add(new Row("Plate","plate "+site.plate()+margin(site.boundary()),ROCK));
        if(!site.inside()) rows.add(new Row("Border","outside the world's border",0xffef806f));
        return new PlaceDescription(groundName,where(site.x(),site.z()),List.copyOf(rows),
                "Read from the planet as it is being built: one cell is about "+group(cellBlocks)+" blocks across.");
    }
    /** A place on the in-game map. {@code explored} is false for a cell nobody has visited, which the atlas knows only
     *  as far as a reveal has granted it. */
    public static PlaceDescription of(AtlasSample sample,int x,int z,int sea,String biomeName,boolean explored,boolean scientific) {
        if(sample==null)
            return new PlaceDescription("Unsurveyed",where(x,z),List.of(),
                    "Nothing has been recorded here. Walk this chunk, or have it revealed, and the atlas will know it.");
        var rows=new ArrayList<Row>();
        boolean water=sample.has(AtlasSample.WATER);
        rows.add(new Row("Ground",water
                ?"water surface at Y "+sample.height()+(sample.has(AtlasSample.DEPTH_KNOWN)?", "+group(sample.height()-sample.floor())+" m deep":", depth unknown")
                :"land, surface at Y "+sample.height()+" ("+sign(sample.height()-sea)+" m above sea)",water?WATER:LAND));
        // V1 recorded surface water but no river/lake flags. Above sea level the
        // survey establishes inland water, not a specific body from the biome ID.
        String body=sample.has(AtlasSample.RIVER)?"river":sample.has(AtlasSample.LAKE)?"lake"
                :sample.height()>sea?"inland water":"sea";
        String surface;
        // The surveyed top can include one layer of snow or frost above the ice.
        // At sea + 1 the ice could be at sea level or inland. Keep explicit body flags.
        if(water&&sample.has(AtlasSample.SNOW)&&!sample.has(AtlasSample.RIVER|AtlasSample.LAKE)
                &&sample.height()==sea+1) {
            surface=sample.has(AtlasSample.WATERFALL)?"waterfall in area, frozen water":"frozen over";
        } else if(sample.has(AtlasSample.WATERFALL)) {
            // A complete survey can summarize many chunks. The sampled ground may be dry.
            surface="waterfall in area";
            if(water) surface+=", "+(sample.has(AtlasSample.SNOW)?"frozen ":"")+body;
            else if(sample.has(AtlasSample.LAKE)&&!sample.has(AtlasSample.RIVER))
                surface+=sample.has(AtlasSample.SNOW)?", lake, snow or ice":", lake";
            else if(sample.has(AtlasSample.SNOW)) surface+=", snow or ice";
            else if(sample.has(AtlasSample.RIVER)) surface+=", river";
        } else {
            surface=water?body+(sample.has(AtlasSample.SNOW)?", frozen over":"")
                    :sample.has(AtlasSample.RIVER)?"a river runs through here"
                    :sample.has(AtlasSample.LAKE)?"lake in area"+(sample.has(AtlasSample.SNOW)?", snow or ice":"")
                    :sample.has(AtlasSample.SNOW)?"snow or ice on the ground":"dry ground";
        }
        rows.add(new Row("Water",surface,WATER));
        if(scientific) {
            rows.add(new Row("Climate",warmth(sample.temperature())+", "+wetness(sample.precipitation()),sample.temperature()<0?COLD:HOT));
            if(sample.province()>=0&&sample.province()<Geology.Province.values().length)
                rows.add(new Row("Rock",pretty(Geology.Province.values()[sample.province()].id()),ROCK));
            if(sample.sediment()>=0&&sample.sediment()<Sediment.values().length)
                rows.add(new Row("Surface",pretty(Sediment.values()[sample.sediment()].name()),ROCK));
            rows.add(new Row("Plate","plate "+sample.plate()+margin(sample.boundary()),ROCK));
            if(sample.flow()>0) rows.add(new Row("Flow",String.format(Locale.ROOT,"%.0f, basin %d",sample.flow(),sample.basin()),WATER));
            double current=Math.hypot(sample.currentX(),sample.currentZ());
            if(current>.01) rows.add(new Row("Current",compass(sample.currentX(),sample.currentZ())+String.format(Locale.ROOT,", %.2f",current),WATER));
        }
        return new PlaceDescription(biomeName,where(x,z),List.copyOf(rows),
                explored?null:"Revealed, not visited: this is the planet's own reading, not a survey of its blocks.");
    }
    /** The one offered start a place happens to be, added to its description. */
    public PlaceDescription with(Row row) {
        var rows=new ArrayList<>(this.rows);rows.add(row);
        return new PlaceDescription(title,where,List.copyOf(rows),note);
    }
    public PlaceDescription withTitle(String newTitle) {return new PlaceDescription(newTitle,where,rows,note);}

    static String where(int x,int z) {return "X "+group(x)+"   Z "+group(z);}
    static String group(int value) {return String.format(Locale.ROOT,"%,d",value);}
    static String sign(int value) {return value>=0?"+"+group(value):group(value);}
    static String margin(int boundary) {
        return switch(boundary) {case 0 -> ", a convergent margin";case 1 -> ", a divergent margin";case 2 -> ", a transform margin";default -> "";};
    }
    static String warmth(double t) {
        return t<-.55?"bitterly cold":t<-.25?"cold":t<.05?"cool":t<.35?"mild":t<.6?"warm":"hot";
    }
    static String wetness(double m) {
        return m<.15?"arid":m<.3?"dry":m<.5?"moderate rain":m<.7?"wet":"very wet";
    }
    static String compass(double dx,double dz) {
        String[] points={"east","south-east","south","south-west","west","north-west","north","north-east"};
        int i=(int)Math.floorMod(Math.round(Math.atan2(dz,dx)/(Math.PI/4)),8);
        return points[i];
    }
    /** "SANDY_LOAM" or "sandy_loam" as "Sandy loam". */
    public static String pretty(String id) {
        String text=id.substring(id.indexOf(':')+1).replace('_',' ').trim().toLowerCase(Locale.ROOT);
        return text.isEmpty()?id:Character.toUpperCase(text.charAt(0))+text.substring(1);
    }

    // ---------------------------------------------------------------- the card it is drawn on

    /** The card's frame, its close box and, where one is offered, its action button. */
    public record Card(SpawnPickView.Rect frame,SpawnPickView.Rect close,SpawnPickView.Rect action) {}
    private static final int PAD=5,ROW=10,TITLE=11,BUTTON=16;

    /** A card for this description, anchored beside the place it names and kept inside the map. It goes to the right of
     *  the point where there is room and to the left where there is not, so it never covers what was just clicked. */
    public static Card card(LoadingView.Canvas c,PlaceDescription d,SpawnPickView.Rect map,double anchorX,double anchorY,String action) {
        // Four fifths of the map at most: wide enough for a row of text, narrow enough to leave the planet showing beside
        // the card rather than swallowing it at the smallest GUI.
        int width=Math.clamp(map.width()*4/5,112,212);
        int lines=0;
        for(var row:d.rows()) if(row.value()!=null&&!row.value().isBlank()) lines++;
        int noteLines=d.note()==null?0:Math.min(3,1+c.width(d.note())/Math.max(1,width-2*PAD));
        int height=PAD+TITLE+ROW+lines*ROW+(noteLines>0?2+noteLines*9:0)+(action!=null?BUTTON+4:0)+PAD;
        height=Math.min(height,map.height()-4);
        int right=(int)Math.round(anchorX)+10,left=(int)Math.round(anchorX)-10-width;
        int x=right+width<=map.x()+map.width()-2?right:left>=map.x()+2?left:map.x()+(map.width()-width)/2;
        x=Math.clamp(x,map.x()+2,map.x()+map.width()-width-2);
        int y=Math.clamp((int)Math.round(anchorY)-height/2,map.y()+2,map.y()+map.height()-height-2);
        var frame=new SpawnPickView.Rect(x,y,width,height);
        var close=new SpawnPickView.Rect(x+width-11,y+2,9,9);
        var button=action==null?new SpawnPickView.Rect(0,0,0,0)
                :new SpawnPickView.Rect(x+PAD,y+height-PAD-BUTTON,width-2*PAD,BUTTON);
        return new Card(frame,close,button);
    }
    public static void draw(LoadingView.Canvas c,Card card,PlaceDescription d,String action) {
        var f=card.frame();
        c.fill(f.x()-1,f.y()-1,f.x()+f.width()+1,f.y()+f.height()+1,0xff3c5b68);
        c.fill(f.x(),f.y(),f.x()+f.width(),f.y()+f.height(),0xf5101f28);
        c.fill(f.x(),f.y(),f.x()+f.width(),f.y()+1,LoadingView.FILL);
        int room=f.width()-2*PAD;
        c.text(SpawnPickView.clip(c,d.title(),room-12),f.x()+PAD,f.y()+PAD,STRONG);
        c.text(SpawnPickView.clip(c,d.where(),room),f.x()+PAD,f.y()+PAD+TITLE,0xff8fa9b6);
        int y=f.y()+PAD+TITLE+ROW;
        int floor=(action==null?f.y()+f.height():card.action().y())-2;
        for(var row:d.rows()) {
            if(row.value()==null||row.value().isBlank()||y+9>floor) continue;
            String label=row.label()+"  ";
            int labelWidth=c.width(label);
            c.text(label,f.x()+PAD,y,0xff7f99a6);
            c.text(SpawnPickView.clip(c,row.value(),room-labelWidth),f.x()+PAD+labelWidth,y,row.color());
            y+=ROW;
        }
        if(d.note()!=null&&y+9<=floor) SpawnPickView.wrap(c,d.note(),f.x()+PAD,y+2,room,3,floor,0xff6f8794);
        // The close box: a cross, so it reads as one at any GUI scale without a font behind it.
        var x=card.close();
        c.fill(x.x(),x.y(),x.x()+x.width(),x.y()+x.height(),0xff20343d);
        for(int i=2;i<x.width()-2;i++) {
            c.fill(x.x()+i,x.y()+i,x.x()+i+1,x.y()+i+1,0xffd3e0e6);
            c.fill(x.x()+x.width()-1-i,x.y()+i,x.x()+x.width()-i,x.y()+i+1,0xffd3e0e6);
        }
        if(action!=null) {
            var b=card.action();
            c.fill(b.x(),b.y(),b.x()+b.width(),b.y()+b.height(),0xe0245046);
            c.fill(b.x(),b.y(),b.x()+b.width(),b.y()+1,0xfff0c75e);
            String text=SpawnPickView.clip(c,action,b.width()-4);
            c.text(text,b.x()+Math.max(2,(b.width()-c.width(text))/2),b.y()+4,STRONG);
        }
    }
}
