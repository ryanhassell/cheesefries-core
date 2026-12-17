package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.PlanetProgress;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** R472. The planet world's loading screen, laid out once for every surface it is drawn on: the game's GUI in the client
 *  (PlanetLoadingScreen, through the GUI graphics) and an image offline (LoadingFramesMain, through Java2D), so a frame
 *  rendered offline is this layout with this text. Pure: no Minecraft types. */
public final class LoadingView {
    private LoadingView() {}
    /** Where the layout draws. Coordinates are the GUI's scaled pixels. */
    public interface Canvas {
        void fill(int x0,int y0,int x1,int y1,int argb);
        void text(String text,int x,int y,int argb);
        int width(String text);
        /** The planet's picture, size by size, if one has been drawn yet. */
        void map(int x,int y,int size);
    }
    /** The client's own last stage, which the server cannot see: its chunks arriving round the player. Null on a server. */
    public record Arrival(String title,double fraction,double seconds) {}
    /** Stable map bounds shared by drawing and the loading screen's pointer hit testing. */
    public record MapLayout(int x,int y,int size) {}
    /** A rectangle of the layout, in the GUI's scaled pixels. */
    public record Column(int x,int y,int width,int height) {}

    static final int BACKGROUND=0xff0d1b24,PANEL=0xff132630,TITLE=0xffe8f0f2,SUBTITLE=0xff96b1c0,DONE=0xff9ce2c7,RUNNING=0xfff0e9ce,
            PENDING=0xff5f7682,BAR=0xff203944,FILL=0xff5fc3a8,FILL_RUNNING=0xfff0c75e,DETAIL=0xff96b1c0,GROUP=0xff7f99a6;
    static final int LINE=11;

    /** The whole screen, width by height GUI pixels: the planet on the left, the stages on the right, the headline and the
     *  whole creation's bar along the bottom. {@code names} turns a stage into the words shown for it (translated in game). */
    public static void draw(Canvas c,int width,int height,List<PlanetProgress.StageView> stages,double seconds,PlanetProgress.Stage headline,
                            Arrival arrival,Function<PlanetProgress.Stage,String> names,long nowMillis) {
        c.fill(0,0,width,height,BACKGROUND);
        int margin=8;
        c.text("Creating the planet",margin,margin,TITLE);
        String elapsed=time(seconds);
        c.text(elapsed,width-margin-c.width(elapsed),margin,SUBTITLE);
        int top=margin+LINE+6,bottom=height-margin-2*LINE-6;
        var layout=mapLayout(width,height);int map=layout.size(),mapX=layout.x(),mapY=layout.y();
        c.fill(mapX-1,mapY-1,mapX+map+1,mapY+map+1,0xff29414f);
        c.fill(mapX,mapY,mapX+map,mapY+map,0xff101f28);
        c.map(mapX,mapY,map);
        int x=mapX+map+12,right=width-margin,y=top;
        c.fill(x-4,top-3,right+3,bottom+2,PANEL);
        boolean planetGroup=true;
        c.text("The planet",x,y,GROUP);y+=LINE+1;
        for(var stage:stages) {
            if(!stage.stage().planet&&planetGroup) {planetGroup=false;y+=3;c.text("The world",x,y,GROUP);y+=LINE+1;}
            if(y>bottom-LINE) break;
            y=row(c,stage,names.apply(stage.stage()),x,right,y,nowMillis);
        }
        if(arrival!=null&&y<=bottom-LINE) {
            y+=2;
            boolean ready=arrival.fraction()>=1;
            dot(c,x,y,ready?PlanetProgress.State.DONE:PlanetProgress.State.RUNNING,nowMillis);
            c.text(arrival.title(),x+9,y,ready?DONE:RUNNING);
            String status=String.format(Locale.ROOT,"%.0f%%",100*Math.min(1,arrival.fraction()));
            c.text(status,right-c.width(status),y,ready?DONE:RUNNING);
            y+=LINE;
            if(!ready) {bar(c,x+9,y,right,arrival.fraction(),FILL_RUNNING);}
        }
        // The headline: what is happening now, in words, and the creation's whole bar.
        int by=height-margin-LINE-4;
        String line=headline(stages,headline,arrival,names);
        c.text(c.width(line)>width-2*margin?clip(c,line,width-2*margin):line,margin,by-LINE,RUNNING);
        bar(c,margin,by,width-margin,overall(stages,arrival),FILL);
    }
    public static MapLayout mapLayout(int width,int height) {
        int margin=8,top=margin+LINE+6,bottom=height-margin-2*LINE-6;
        int size=Math.max(48,Math.min(bottom-top,(int)((width-2*margin)*.46)));
        return new MapLayout(margin,top+Math.max(0,(bottom-top-size)/2),size);
    }
    /** The column the stage list fills, exactly as {@link #draw} fills it. The spawn picker covers this column while it is
     *  open, and it has to cover all of it: a stage row showing through an opaque panel reads as a drawing fault. */
    public static Column stageColumn(int width,int height) {
        int margin=8,top=margin+LINE+6,bottom=height-margin-2*LINE-6;
        var map=mapLayout(width,height);
        int x=map.x()+map.size()+12;
        return new Column(x-4,top-3,Math.max(1,width-margin+3-(x-4)),Math.max(1,bottom+2-(top-3)));
    }
    /** One stage: its mark, its name, its count and time; under a running stage its bar and what it is doing. */
    static int row(Canvas c,PlanetProgress.StageView stage,String name,int x,int right,int y,long nowMillis) {
        var state=stage.state();
        int color=state==PlanetProgress.State.DONE?DONE:state==PlanetProgress.State.RUNNING?RUNNING:PENDING;
        dot(c,x,y,state,nowMillis);
        String status=status(stage);
        int room=right-(x+9)-(status.isEmpty()?0:c.width(status)+6);
        c.text(c.width(name)>room?clip(c,name,room):name,x+9,y,color);
        if(!status.isEmpty()) c.text(status,right-c.width(status),y,color);
        y+=LINE;
        if(state==PlanetProgress.State.RUNNING) {
            double fraction=stage.fraction();
            if(Double.isNaN(fraction)) sweep(c,x+9,y,right,nowMillis);else bar(c,x+9,y,right,fraction,FILL_RUNNING);
            y+=5;
            String detail=stage.detail();
            if(detail!=null&&!detail.isBlank()) {c.text(clip(c,detail,right-(x+9)),x+9,y,DETAIL);y+=LINE;}
            y+=1;
        }
        return y;
    }
    /** A stage's count and time: "37 of 128  12.4 s", "9  3.1 s", "2.2 s", or nothing while it waits. */
    static String status(PlanetProgress.StageView stage) {
        if(stage.state()==PlanetProgress.State.PENDING) return "";
        String count=stage.total()>0?stage.done()+" of "+stage.total():stage.done()>0?Integer.toString(stage.done()):"";
        String time=time(stage.seconds());
        return count.isEmpty()?time:count+"  "+time;
    }
    static String headline(List<PlanetProgress.StageView> stages,PlanetProgress.Stage headline,Arrival arrival,Function<PlanetProgress.Stage,String> names) {
        boolean worldDone=true;
        for(var stage:stages) if(!stage.stage().planet&&stage.state()!=PlanetProgress.State.DONE) worldDone=false;
        if(arrival!=null&&(worldDone||headline==null)) return arrival.fraction()>=1?arrival.title()+": done":arrival.title()+"...";
        if(headline==null) return "Getting ready...";
        var view=stages.get(headline.ordinal());
        if(view.state()==PlanetProgress.State.DONE) return names.apply(headline)+": done";
        return names.apply(headline)+(view.total()>0?": "+view.done()+" of "+view.total():"...");
    }
    /** The creation as a whole: each stage an equal share, a running one by its own count where it has one and half way
     *  where it has none; the client's arrival one more share. */
    static double overall(List<PlanetProgress.StageView> stages,Arrival arrival) {
        double sum=0;int n=0;
        for(var stage:stages) {
            n++;
            sum+=switch(stage.state()) {
                case DONE -> 1;
                case RUNNING -> Double.isNaN(stage.fraction())?.5:stage.fraction();
                case PENDING -> 0;
            };
        }
        if(arrival!=null) {n++;sum+=Math.min(1,arrival.fraction());}
        return n==0?0:sum/n;
    }
    static void dot(Canvas c,int x,int y,PlanetProgress.State state,long nowMillis) {
        int top=y+2;
        switch(state) {
            case DONE -> c.fill(x,top,x+5,top+5,DONE);
            case RUNNING -> {
                // A pulse, so a stage with no count still reads as working.
                double phase=.5+.5*Math.sin(nowMillis/180.0);
                c.fill(x,top,x+5,top+5,mix(0xff7a6a3a,FILL_RUNNING,phase));
            }
            case PENDING -> {c.fill(x,top,x+5,top+1,PENDING);c.fill(x,top+4,x+5,top+5,PENDING);c.fill(x,top,x+1,top+5,PENDING);c.fill(x+4,top,x+5,top+5,PENDING);}
        }
    }
    static void bar(Canvas c,int x0,int y,int x1,double fraction,int color) {
        c.fill(x0,y,x1,y+3,BAR);
        int fill=(int)Math.round((x1-x0)*Math.clamp(fraction,0,1));
        if(fill>0) c.fill(x0,y,x0+fill,y+3,color);
    }
    /** A stage with no count: a short block sliding along its bar. */
    static void sweep(Canvas c,int x0,int y,int x1,long nowMillis) {
        c.fill(x0,y,x1,y+3,BAR);
        int span=x1-x0,block=Math.max(6,span/6);
        int at=(int)((nowMillis/8)%(span+block))-block;
        c.fill(Math.max(x0,x0+at),y,Math.min(x1,x0+at+block),y+3,FILL_RUNNING);
    }
    static String time(double seconds) {
        if(seconds<60) return String.format(Locale.ROOT,"%.1f s",seconds);
        long whole=(long)seconds;
        return String.format(Locale.ROOT,"%d:%02d",whole/60,whole%60);
    }
    static String clip(Canvas c,String text,int room) {
        if(c.width(text)<=room) return text;
        int end=text.length();
        while(end>0&&c.width(text.substring(0,end)+"...")>room) end--;
        return text.substring(0,end)+"...";
    }
    static int mix(int a,int b,double t) {return MapRaster.mix(a,b,Math.clamp(t,0,1));}
}
