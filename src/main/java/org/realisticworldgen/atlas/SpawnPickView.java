package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.PlanetProgress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** R472. The initial-spawn picker drawn over the planet's loading screen: its layout, its hit testing and its drawing,
 *  once, for every surface the loading screen is drawn on -- the game's GUI ({@code PlanetLoadingRenderer}) and an image
 *  offline ({@code LoadingFramesMain}). Pure: no Minecraft types, no state, nothing to tick.
 *
 *  WHY THE GEOMETRY LIVES HERE. Hit testing and drawing have to agree exactly, or a button lights where it cannot be
 *  pressed. {@link #layout} is the single answer to where everything is, and both the drawing below and the screen's
 *  pointer handling ask it. The words are handed in ({@link Words}) so the game can translate them and a tool can not. */
public final class SpawnPickView {
    private SpawnPickView() {}
    public record Rect(int x,int y,int width,int height) {
        public boolean contains(double px,double py) {return px>=x&&px<x+width&&py>=y&&py<y+height;}
        public boolean valid() {return width>0&&height>0;}
    }
    /** What is picked: a recommendation by its index, or a point of the player's own ({@link #CUSTOM}). */
    public static final int CUSTOM=-1;
    public record Pick(int x,int z,int radius,int index) {}
    /** What is under the pointer, in words already chosen for the reader's language. */
    public record Readout(String where,String what) {}
    /** A recommendation's marker on the globe, in screen pixels, with its one-based number. */
    public record Label(int x,int y,int number,PlanetProgress.SpawnDifficulty difficulty) {}
    /** Every word the picker says. The client fills this from the language file; a tool uses {@link #english}. */
    public record Words(String title,String hint,String controls,String custom,String customDetail,String confirm,
                        String clear,String automatic,String pick,String land,String sea,String elevation,String depth,
                        String outsideBorder,String ocean,String offPlanet,String notReady,String waiting) {}
    public static Words english() {
        return new Words("Choose Your Start",
                "Click any place on the planet to read what is there, and pick your start from its card.",
                "Drag to turn  -  Scroll to zoom  -  Enter to spawn  -  Esc to close",
                "Your own marker","The game searches this broad area for safe, dry ground.",
                "Spawn Here","Clear Pick","Automatic Spawn","Pick This Region","land","sea","above sea","deep",
                "That point is outside the world's border.","That region is all ocean. Choose one with dry land.",
                "Click on the planet, not past its edge.","The planet is still being built.","Finding a safe spawn...");
    }

    /** The panel's fixed rows. A card is a recommendation; the detail block and the buttons follow it. */
    private static final int CARD=26,GAP=2,BUTTON=16,PAD=4,TITLE_ROW=17;
    /** More than this many offered starts and the list goes compact: a one-line row each, under a header per difficulty. */
    private static final int FULL_CARDS=4,ROW=11,ROW_GAP=1,HEADER=9;

    /** Where everything is for one screen size. The map is the loading screen's own map square, so a pick lands where the
     *  planet is drawn; the panel takes the column the stage list uses, which the picker covers while it is open. */
    public record Layout(Rect map,Rect panel,List<Rect> cards,Rect confirm,Rect clear,Rect automatic,int detailY,int detailWidth,
                         List<Header> headers) {
        public Layout(Rect map,Rect panel,List<Rect> cards,Rect confirm,Rect clear,Rect automatic,int detailY,int detailWidth) {
            this(map,panel,cards,confirm,clear,automatic,detailY,detailWidth,List.of());
        }
    }
    /** A group heading in the compact list: where it is drawn and which difficulty it names. */
    public record Header(Rect rect,PlanetProgress.SpawnDifficulty difficulty) {}
    /** True when a card this high is a compact row rather than the full two-line card. */
    public static boolean compact(Rect card) {return card.height()<CARD;}

    public static Layout layout(int width,int height,int recommendations,boolean picked) {
        return layout(width,height,recommendations,picked,null);
    }
    /** The layout for a list of offered starts: with more than four they are compact rows grouped under a header per difficulty. */
    public static Layout layout(int width,int height,List<PlanetProgress.SpawnRecommendation> recommendations,boolean picked) {
        return layout(width,height,recommendations.size(),picked,recommendations);
    }
    private static Layout layout(int width,int height,int recommendations,boolean picked,List<PlanetProgress.SpawnRecommendation> list) {
        var map=LoadingView.mapLayout(width,height);
        var mapRect=new Rect(map.x(),map.y(),map.size(),map.size());
        // Exactly the stage column, so nothing of the list behind can show round the picker's edges.
        var column=LoadingView.stageColumn(width,height);
        var panel=new Rect(column.x(),column.y(),column.width(),column.height());
        var cards=new ArrayList<Rect>();var headers=new ArrayList<Header>();
        boolean rows=recommendations>FULL_CARDS;
        int y=panel.y()+(rows?TITLE_ROW-3:TITLE_ROW),cardHeight=rows?ROW:CARD,step=rows?ROW+ROW_GAP:CARD+GAP;
        PlanetProgress.SpawnDifficulty group=null;
        for(int i=0;i<recommendations;i++) {
            if(rows&&list!=null&&list.get(i).difficulty()!=group) {
                group=list.get(i).difficulty();
                if(y+HEADER+cardHeight>panel.y()+panel.height()-2*(BUTTON+GAP)-PAD) break;
                headers.add(new Header(new Rect(panel.x()+PAD,y,Math.max(1,panel.width()-2*PAD),HEADER),group));y+=HEADER;
            }
            var card=new Rect(panel.x()+PAD,y,Math.max(1,panel.width()-2*PAD),cardHeight);
            // A tiny window may not have room for every card; one that would run into the buttons is simply not offered.
            if(card.y()+cardHeight>panel.y()+panel.height()-2*(BUTTON+GAP)-PAD) break;
            cards.add(card);y+=step;
        }
        int detailY=y+2,detailWidth=Math.max(1,panel.width()-2*PAD);
        int row2=panel.y()+panel.height()-PAD-BUTTON,row1=row2-BUTTON-GAP;
        int inner=Math.max(1,panel.width()-2*PAD);
        var confirm=picked?new Rect(panel.x()+PAD,row1,inner,BUTTON):new Rect(0,0,0,0);
        // With nothing picked the automatic spawn is the only button, and it takes the whole bottom row.
        var clear=picked?new Rect(panel.x()+PAD,row2,(inner-GAP)/2,BUTTON):new Rect(0,0,0,0);
        var automatic=picked
                ?new Rect(panel.x()+PAD+(inner-GAP)/2+GAP,row2,inner-(inner-GAP)/2-GAP,BUTTON)
                :new Rect(panel.x()+PAD,row2,inner,BUTTON);
        return new Layout(mapRect,panel,List.copyOf(cards),confirm,clear,automatic,detailY,detailWidth,List.copyOf(headers));
    }

    /** Everything the picker draws at one moment. {@code highlight} and {@code labels} are the parts that needed a camera,
     *  projected by the caller from {@link #region} and {@link #labels}; {@code sea} turns a recommendation's world height
     *  into the metres above sea a player reads. */
    public record State(List<PlanetProgress.SpawnRecommendation> recommendations,Pick pick,Readout hover,String message,
                        boolean waiting,Rect highlight,List<Label> labels,int sea) {}

    /** The picker over the map that has already been drawn. */
    public static void draw(LoadingView.Canvas c,Layout l,Words w,State state) {
        var recommendations=state.recommendations();var pick=state.pick();var hover=state.hover();
        var message=state.message();boolean waiting=state.waiting();var highlight=state.highlight();var labels=state.labels();
        if(highlight!=null&&highlight.valid()) {
            int x0=Math.max(l.map().x(),highlight.x()),x1=Math.min(l.map().x()+l.map().width(),highlight.x()+highlight.width());
            int y0=Math.max(l.map().y(),highlight.y()),y1=Math.min(l.map().y()+l.map().height(),highlight.y()+highlight.height());
            if(x1>x0&&y1>y0) {
                c.fill(x0,y0,x1,y1,0x223fc3a8);
                c.fill(x0,y0,x1,y0+1,MARK);c.fill(x0,y1-1,x1,y1,MARK);c.fill(x0,y0,x0+1,y1,MARK);c.fill(x1-1,y0,x1,y1,MARK);
            }
        }
        // The offered regions are named, not numbered, wherever their name fits; MapLabels keeps them off each other and
        // off the markers, and falls back to the bare number where a name will not go.
        if(labels!=null&&!labels.isEmpty()) {
            var requests=new ArrayList<MapLabels.Request>();
            for(var label:labels) {
                if(!l.map().contains(label.x(),label.y())) continue;
                String name=label.number()<=recommendations.size()?recommendations.get(label.number()-1).title():null;
                String number=Integer.toString(label.number());
                requests.add(new MapLabels.Request(label.x(),label.y(),name==null?number:number+". "+name,number,
                        difficultyColor(label.difficulty()),-label.number(),6));
            }
            MapLabels.draw(c,MapLabels.place(requests,new MapLabels.Bounds(l.map().x(),l.map().y(),l.map().width(),l.map().height()),c::width));
        }
        // The readout sits inside the map, at the top, where the pointer is looking.
        String line=message!=null?message:hover!=null?hover.where()+"   "+hover.what():null;
        if(line!=null) {
            int room=Math.max(24,l.map().width()-8);
            String shown=clip(c,line,room);
            c.fill(l.map().x()+2,l.map().y()+2,l.map().x()+l.map().width()-2,l.map().y()+15,0xd90d1b24);
            c.text(shown,l.map().x()+4,l.map().y()+4,message!=null?0xfff0c75e:0xffe8f0f2);
        }
        var p=l.panel();
        c.fill(p.x(),p.y(),p.x()+p.width(),p.y()+p.height(),0xff132630);
        c.fill(p.x(),p.y(),p.x()+p.width(),p.y()+1,LoadingView.FILL);
        c.text(clip(c,w.title(),p.width()-2*PAD),p.x()+PAD+1,p.y()+5,LoadingView.TITLE);
        // The list can be emptied by the server the instant the choice is over, so never index past the one handed in.
        for(var header:l.headers()) {
            int accent=difficultyColor(header.difficulty());
            long count=recommendations.stream().filter(r->r.difficulty()==header.difficulty()).count();
            c.text(clip(c,header.difficulty().label.toUpperCase(Locale.ROOT)+"  ("+count+")",header.rect().width()),
                    header.rect().x()+1,header.rect().y(),accent);
        }
        for(int i=0;i<Math.min(l.cards().size(),recommendations.size());i++) {
            var recommendation=recommendations.get(i);var card=l.cards().get(i);
            boolean active=pick!=null&&pick.index()==i;
            int accent=difficultyColor(recommendation.difficulty());
            c.fill(card.x(),card.y(),card.x()+card.width(),card.y()+card.height(),active?0xff29474f:0xff1b3540);
            c.fill(card.x(),card.y(),card.x()+2,card.y()+card.height(),accent);
            if(compact(card)) {
                String brief=recommendation.brief()==null?"":recommendation.brief();
                int briefWidth=brief.isEmpty()?0:Math.min(c.width(brief)+4,card.width()/2);
                c.text(clip(c,(i+1)+". "+recommendation.title(),card.width()-12-briefWidth),card.x()+5,card.y()+2,LoadingView.TITLE);
                if(briefWidth>0) c.text(clip(c,brief,briefWidth-4),card.x()+card.width()-briefWidth,card.y()+2,0xff7f98a6);
                continue;
            }
            c.text(clip(c,(i+1)+". "+recommendation.title(),card.width()-8),card.x()+5,card.y()+3,LoadingView.TITLE);
            c.text(clip(c,recommendation.difficulty().label,card.width()-8),card.x()+5,card.y()+14,accent);
        }
        int y=l.detailY();int room=l.detailWidth();int floor=(l.confirm().valid()?l.confirm().y():l.automatic().y())-4;
        if(waiting) {
            wrap(c,w.waiting(),p.x()+PAD,y,room,3,floor,0xfff0e9ce);
        } else if(pick==null) {
            y=wrap(c,w.hint(),p.x()+PAD,y,room,3,floor,0xff96b1c0);
            wrap(c,w.controls(),p.x()+PAD,y+3,room,2,floor,0xff5f7682);
        } else if(pick.index()>=0&&pick.index()<recommendations.size()) {
            var recommendation=recommendations.get(pick.index());
            c.text(clip(c,recommendation.title(),room),p.x()+PAD,y,LoadingView.TITLE);
            c.text(clip(c,recommendation.difficulty().label+"   "+sign(recommendation.elevation()-state.sea())+" m "+w.elevation(),room),
                    p.x()+PAD,y+11,difficultyColor(recommendation.difficulty()));
            wrap(c,recommendation.description(),p.x()+PAD,y+23,room,4,floor,0xffb8cbd4);
        } else {
            c.text(clip(c,w.custom(),room),p.x()+PAD,y,LoadingView.TITLE);
            c.text(clip(c,"X "+group(pick.x())+"   Z "+group(pick.z()),room),p.x()+PAD,y+11,0xfff0c75e);
            wrap(c,w.customDetail(),p.x()+PAD,y+23,room,4,floor,0xffb8cbd4);
        }
        if(l.confirm().valid()) button(c,l.confirm(),w.confirm(),true,waiting);
        if(l.clear().valid()) button(c,l.clear(),w.clear(),false,waiting);
        button(c,l.automatic(),w.automatic(),false,waiting);
    }

    // ---------------------------------------------------------------- the map, as it was drawn
    //
    // Every hit test and every mark asks these, against the camera the picture on screen was drawn with, so the point a
    // player clicks is the point they are looking at. The map texture is square and drawn to fill the map square.

    /** Where a world point falls on the drawn map, or null when it is round the far side of the globe. */
    public static double[] at(Rect map,int textureSize,MapRaster.Camera camera,double x,double z,double h) {
        double[] v=MapRaster.screen(textureSize,camera,x,z,h);
        if(v[3]==0) return null;
        return new double[]{map.x()+v[0]/textureSize*map.width(),map.y()+v[1]/textureSize*map.height()};
    }
    /** The block position under a point on the drawn map, or null past the planet's edge. */
    public static double[] world(Rect map,int textureSize,MapRaster.Camera camera,double px,double py) {
        return world(map,textureSize,camera,px,py,null);
    }
    public static double[] world(Rect map,int textureSize,MapRaster.Camera camera,double px,double py,LoadingMap.Prepared prepared) {
        double scale=textureSize/(double)map.width();
        double tx=(px-map.x())*scale,ty=(py-map.y())*scale;
        return prepared==null?MapRaster.unproject(textureSize,camera,tx,ty)
                :MapRaster.unprojectDense(textureSize,camera,prepared.points(),prepared.cells(),tx,ty);
    }
    /** The picked region as a square on the map, or null when it cannot be seen. */
    public static Rect region(Rect map,int textureSize,MapRaster.Camera camera,double x,double z,double h,int radius) {
        double[] at=at(map,textureSize,camera,x,z,h);
        if(at==null) return null;
        int r=Math.max(5,(int)Math.round(radius/camera.span()*map.width()));
        return new Rect((int)Math.round(at[0])-r,(int)Math.round(at[1])-r,r*2,r*2);
    }
    /** The offered regions' numbers where they fall on the globe. Empty in the close view, where the numbers would sit on
     *  a region the player has already chosen. */
    public static List<Label> labels(Rect map,int textureSize,MapRaster.Camera camera,List<PlanetProgress.SpawnRecommendation> recommendations) {
        if(camera==null||camera.regional()) return List.of();
        var out=new ArrayList<Label>();
        for(int i=0;i<recommendations.size();i++) {
            var recommendation=recommendations.get(i);
            var at=at(map,textureSize,camera,recommendation.x(),recommendation.z(),recommendation.elevation());
            if(at!=null) out.add(new Label((int)Math.round(at[0]),(int)Math.round(at[1]),i+1,recommendation.difficulty()));
        }
        return List.copyOf(out);
    }

    /** The words for a point under the pointer. The two nouns are handed in translated; the numbers are numbers. */
    public static Readout readout(PlanetProgress.Site site,String groundName,Words w) {
        String where="X "+group(site.x())+"   Z "+group(site.z());
        String what=site.water()
                ?groundName+"  -  "+w.sea()+" "+group(site.elevation())+" m "+w.depth()
                :groundName+"  -  "+w.land()+" "+sign(site.elevation())+" m "+w.elevation();
        return new Readout(where,what);
    }
    /** Why a pick was refused, in words. Null when it was not. */
    public static String refusal(PlanetProgress.Refusal refusal,Words w) {
        return switch(refusal) {
            case NONE -> null;
            case OFF_PLANET -> w.offPlanet();
            case OUTSIDE_BORDER -> w.outsideBorder();
            case OCEAN -> w.ocean();
            case NOT_READY -> w.notReady();
        };
    }
    public static int difficultyColor(PlanetProgress.SpawnDifficulty difficulty) {
        return switch(difficulty) {case EASY -> 0xff67d39f;case MODERATE -> 0xfff0c75e;case CHALLENGING -> 0xffef806f;};
    }
    private static final int MARK=0xfff0c75e;
    private static void button(LoadingView.Canvas c,Rect r,String label,boolean primary,boolean disabled) {
        int face=disabled?0xe01a2c34:primary?0xe0245046:0xe0203944;
        c.fill(r.x(),r.y(),r.x()+r.width(),r.y()+r.height(),face);
        c.fill(r.x(),r.y(),r.x()+r.width(),r.y()+1,disabled?0xff3d5058:primary?MARK:LoadingView.FILL);
        String text=clip(c,label,r.width()-4);
        c.text(text,r.x()+Math.max(2,(r.width()-c.width(text))/2),r.y()+4,disabled?0xff6d8390:LoadingView.TITLE);
    }
    /** Thousands separated, so a six-figure coordinate can be read at a glance. */
    static String group(int value) {return String.format(Locale.ROOT,"%,d",value);}
    static String sign(int value) {return value>=0?"+"+group(value):group(value);}
    static String clip(LoadingView.Canvas c,String text,int room) {
        if(room<=0) return "";
        if(c.width(text)<=room) return text;
        int end=text.length();
        while(end>0&&c.width(text.substring(0,end)+"...")>room) end--;
        return text.substring(0,end)+"...";
    }
    /** Wrapped on spaces, at most {@code lines} of them and never below {@code floor}; returns the y after the last line. */
    static int wrap(LoadingView.Canvas c,String text,int x,int y,int room,int lines,int floor,int color) {
        var remaining=text==null?"":text.trim();
        for(int line=0;line<lines&&!remaining.isEmpty();line++) {
            if(y+9>floor) return y;
            int end=remaining.length();
            while(end>0&&c.width(remaining.substring(0,end))>room) end--;
            if(end<=0) return y;
            String part=remaining.substring(0,end);
            if(end<remaining.length()) {
                int space=part.lastIndexOf(' ');
                if(space>0) part=part.substring(0,space);
                else if(line==lines-1) part=clip(c,remaining,room);
            }
            boolean last=line==lines-1&&part.length()<remaining.length();
            c.text(last?clip(c,part+"...",room):part,x,y,color);
            remaining=remaining.substring(Math.min(remaining.length(),part.length())).trim();
            y+=LoadingView.LINE-1;
        }
        return y;
    }
}
