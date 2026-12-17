package org.realisticworldgen.atlas;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class MapLabels {
    private MapLabels() {}
    /** A name to place: its anchor in screen pixels, what it says, its colour, how important it is (higher first) and how
     *  far from the anchor the marker itself reaches, which the label must clear. */
    public record Request(double x,double y,String text,String shortText,int color,int priority,int markerRadius) {
        public Request(double x,double y,String text,int color,int priority,int markerRadius) {this(x,y,text,null,color,priority,markerRadius);}
    }
    /** A name that found room, at the top-left corner its text is drawn from. */
    public record Placed(int x,int y,String text,int color) {}
    /** Where names may go, in screen pixels. */
    public record Bounds(int x,int y,int width,int height) {}

    /** Text line height, and the padding a label's box keeps around its letters. */
    private static final int LINE=9,PAD=2;
    /** Offsets tried in order: beside, then over and under, then the corners. */
    private static final int[][] SIDES={{1,0},{-1,0},{0,-1},{0,1},{1,-1},{-1,-1},{1,1},{-1,1}};
    /** The dark the halo is written in. Deliberately not black: on a dark sea a pure black halo reads as a smudge. */
    public static final int HALO=0xd90b1620;

    public static List<Placed> place(List<Request> requests,Bounds bounds,java.util.function.ToIntFunction<String> width) {
        var ordered=new ArrayList<>(requests);
        ordered.sort(Comparator.comparingInt(Request::priority).reversed());
        var taken=new ArrayList<int[]>();
        // Every anchor is an obstacle from the start, including the anchors of labels that will be dropped: a name must
        // not cover a marker whether or not that marker got a name of its own.
        for(var request:requests) {
            int r=Math.max(1,request.markerRadius());
            taken.add(new int[]{(int)Math.round(request.x())-r,(int)Math.round(request.y())-r,2*r,2*r});
        }
        var out=new ArrayList<Placed>();
        for(var request:ordered) {
            if(request.text()==null||request.text().isEmpty()) continue;
            int gap=Math.max(3,request.markerRadius()+2);
            // The full name first; where it will not fit anywhere, the short form (a number, say) rather than nothing.
            var texts=request.shortText()==null||request.shortText().equals(request.text())
                    ?new String[]{request.text()}:new String[]{request.text(),request.shortText()};
            placed:
            for(String text:texts) {
                int w=width.applyAsInt(text);
                if(w<=0) continue;
                for(int[] side:SIDES) {
                    int x=(int)Math.round(request.x())+(side[0]>0?gap:side[0]<0?-gap-w:-w/2);
                    int y=(int)Math.round(request.y())+(side[1]>0?gap:side[1]<0?-gap-LINE:-LINE/2);
                    int[] box={x-PAD,y-PAD,w+2*PAD,LINE+2*PAD};
                    if(box[0]<bounds.x()||box[1]<bounds.y()||box[0]+box[2]>bounds.x()+bounds.width()||box[1]+box[3]>bounds.y()+bounds.height()) continue;
                    boolean clear=true;
                    for(var other:taken) if(overlap(box,other)) {clear=false;break;}
                    if(!clear) continue;
                    taken.add(box);out.add(new Placed(x,y,text,request.color()));
                    break placed;
                }
            }
        }
        return List.copyOf(out);
    }
    private static boolean overlap(int[] a,int[] b) {
        return a[0]<b[0]+b[2]&&b[0]<a[0]+a[2]&&a[1]<b[1]+b[3]&&b[1]<a[1]+a[3];
    }
    /** One name with its halo. */
    public static void draw(LoadingView.Canvas c,Placed label) {draw(c,label.x(),label.y(),label.text(),label.color());}
    public static void draw(LoadingView.Canvas c,int x,int y,String text,int color) {
        for(int[] side:new int[][]{{-1,0},{1,0},{0,-1},{0,1},{-1,-1},{1,-1},{-1,1},{1,1}}) c.text(text,x+side[0],y+side[1],HALO);
        c.text(text,x,y,color);
    }
    public static void draw(LoadingView.Canvas c,List<Placed> labels) {for(var label:labels) draw(c,label);}
}
