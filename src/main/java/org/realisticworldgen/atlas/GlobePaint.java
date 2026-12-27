package org.realisticworldgen.atlas;

/** Miniature cartographic marks on the natural relief chart. One byte per
 * painted square, independent of window size, spin, and survey progress. */
final class GlobePaint {
    static final int WIDTH=640;
    private static final int HEIGHT=WIDTH/2;
    private final byte[] ink=new byte[WIDTH*HEIGHT];

    // The globe only uses terrain marks for lowlands and water. Mountains
    // are the measured relief itself and have no icon.
    private static final String[] GROVE={
        ".....p..",
        "..p..e..",
        "..e.aep.",
        ".aep.ep.",
        ".ee.aepp",
        "aeppeepp",
        "..p..p..",
        "........"};
    private static final String[] SWELL={
        "........",
        "........",
        "..ff....",
        ".ftst.ff",
        "tsssttss",
        "...ss...",
        "........",
        "........"};
    private static final String[] DUNE={
        "........",
        "........",
        "....ll..",
        "..llgrl.",
        ".lgggrrg",
        "gggrr..r",
        "........",
        "........"};

    // A few strokes together, then a longer open stretch. Each pair is
    // an anchor within a 128 by 64 section of the printed chart.
    private static final int[] ANCHORS={
        3,4,  22,1,  35,6,   62,9,   82,2,   105,8,
        11,16, 42,21,  53,18,  77,23,  94,18,  114,25,
        1,33,  22,27,  33,32,  61,34,  72,37,  103,33,
        15,44, 42,47,  55,50,  86,42,  97,50,  116,45,
        2,55,  27,54,  70,55,  110,55};

    GlobePaint(byte[] land,int n) {
        for(int row=0;row<HEIGHT;row+=64) for(int col=0;col<WIDTH;col+=128) {
            for(int i=0;i<ANCHORS.length;i+=2) {
                int x=col+ANCHORS[i],y=row+ANCHORS[i+1];
                // Leave the converging longitudes at the caps free of lettering.
                if(y<32||y>=HEIGHT-40) continue;
                int kind=at(land,n,x+4,y+4);
                String[] mark=switch(kind) {
                    case 0 -> i%4==0?SWELL:null;
                    case 3 -> DUNE;
                    case 4 -> GROVE;
                    default -> null;
                };
                if(mark==null||!supported(land,n,x,y,kind,mark)) continue;
                stamp(x,y,mark);
            }
        }
    }

    private void stamp(int x,int y,String[] mark) {
        for(int v=0;v<8;v++) for(int u=0;u<8;u++)
            ink[(y+v)*WIDTH+x+u]=(byte)mark[v].charAt(u);
    }

    private static int at(byte[] land,int n,int x,int y) {
        return land[((2*y+1)*n/(2*HEIGHT))*n+(2*x+1)*n/(2*WIDTH)];
    }

    // Keep the existing coast filter. A printed square becomes
    // four on the close sheet. Checking only its centre can miss a snow line or
    // mountain edge that passes through one of those four samples.
    private static boolean supported(byte[] land,int n,int x,int y,int kind,String[] mark) {
        for(int v=0;v<8;v++) for(int u=0;u<8;u++) if(mark[v].charAt(u)!='.') {
            int ground=at(land,n,x+u,y+v);
            if(ground==2||(ground==0)!=(kind==0)) return false;
            if(kind==0) continue;
            int left=(4*(x+u)+1)*n/(4*WIDTH),right=(4*(x+u)+3)*n/(4*WIDTH);
            int top=(4*(y+v)+1)*n/(4*HEIGHT),bottom=(4*(y+v)+3)*n/(4*HEIGHT);
            for(int j=top;j<=bottom;j++) for(int i=left;i<=right;i++)
                if(land[j*n+i]>=5) return false; // ice or mountain
        }
        return true;
    }

    // Palette bands match the shelves of the model. The broad painted areas
    // end in pixel steps, with no interpolated colors across a biome edge.
    static int pigment(int kind,int h) {
        if(kind==0) {
            if(h>=-10) return 0xff74bdce;
            if(h>=-24) return 0xff4e98c8;
            if(h>=-46) return 0xff3676c3;
            if(h>=-78) return 0xff315da5;
            if(h>=-124) return 0xff284886;
            return 0xff213561;
        }
        if(kind==2) return 0xff478fd0;
        if(kind==5) return h<40?0xff97bbba:h<95?0xffbdd6dc:h<167?0xffe1edf6:0xfff7fbff;
        if(h>=275) return 0xfff1f7ff;
        if(h>=239) return 0xffc4cfda;
        if(h>=203) return 0xff989997;
        if(h>=167) return 0xff827c75;
        if(h>=131) return 0xff906c51;
        if(h>=95) return 0xff9c8751;
        return switch(kind) {
            case 3 -> h<30?0xffe8daa3:h<65?0xffd6bf87:0xffbd925f;
            case 4 -> h<26?0xff649142:h<58?0xff467c3d:0xff366544;
            default -> h<32?0xff94bc54:h<64?0xff81ab49:0xff93a64c;
        };
    }

    // The pen has a lit and a shaded stroke per material. Use the climb to
    // the next square only to choose the stroke, never as a smooth gradient.
    static int slope(int kind,int h,int light) {
        if(light==0||kind==0||kind==2) return pigment(kind,h);
        if(kind==5||h>=239) return light>0?0xfffbfdff:0xff95aecb;
        if(h>=95) {
            if(light>0) return h>=203?0xffccc9ba:0xffc4a273;
            if(h>=167) return 0xff545564;
            return 0xff664d3a;
        }
        if(kind==4) return light>0?0xff77a447:0xff2b543d;
        if(kind==3) return light>0?0xfff3e1ab:0xffb88c57;
        return light>0?0xffb1cb67:0xff58823b;
    }

    static int strand(boolean water,boolean sun,int coast) {
        // A pale line of sand with a single contrasting sea-side keyline.
        // A custom coastline swatch always takes precedence on land.
        if(water) return sun?0xffa2dae0:0xff244a7f;
        if(coast!=0xfff3e3b5) return coast;
        return sun?0xfff5e5aa:0xffd3be87;
    }

    // Rows run along the rock, not down the projected surface. The broad
    // bands retain their height throughout a spin, including at cube folds.
    private static final String[] ROCK={
        "dd..rrr.....dd..", "..dd...rrrr....r",
        "...r..dd.....r..", "rr.......rr.....",
        "....dd........rr", "rr.....rr.dd....",
        "...r.dd.....rr..", "..d.....rr.....d",
        "r....rr....d..rr", "...d....rr......",
        "....rrr....dd...", "rr.....dd.....rr"};
    private static final int[] WALL={
        0xff76614f,0xff89705b,0xff8f7b69,0xff867974,
        0xff857d76,0xff9a9187,0xff8e8e8b,0xff999998,
        0xff929aa3,0xffabb2b8,0xffa6b4c3,0xffc7d5e0};
    static int cliff(double x,double y,double z,double level) {
        // A shared triangle edge can interpolate an exact course just
        // below its index. Use the same tie rule as the rock columns.
        int row=Math.clamp((int)(level*2+1e-10),0,WALL.length-1);
        // Use the same ray on the unraised cube for every course. Otherwise
        // the growing radius advances all three coordinates across the rock
        // pattern at once near a corner, even within one course.
        double scale=100/Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
        // Keep exact grid lines on the same side after rescaling a ray.
        int col=((int)Math.floor(x*scale+1e-10)+(int)Math.floor(y*scale+1e-10)
                +(int)Math.floor(z*scale+1e-10))&15;
        return switch(ROCK[row].charAt(col)) {
            case 'r' -> MapRaster.shade(WALL[row],1.07);
            case 'd' -> MapRaster.shade(WALL[row],.91);
            default -> WALL[row];
        };
    }

    int decorate(int base,int x,int y,boolean water,boolean close) {
        byte mark=ink[y*WIDTH+x];
        if(mark==0||mark=='.'||water!=(mark=='f'||mark=='t'||mark=='s')) return base;
        // Only the dune hatch remains legible on the overview.
        if(!close && mark!='l' && mark!='g' && mark!='r') return base;
        return switch(mark) {
            case 'l' -> 0xfffff2bf;
            case 'g' -> 0xffcfb578;
            case 'r' -> 0xff99653f;
            case 'a' -> 0xffafd868;
            case 'e' -> 0xff5e953f;
            case 'p' -> 0xff203f2e;
            case 'f' -> MapRaster.mix(base,0xffbcdeee,.82);
            case 't' -> MapRaster.mix(base,0xff76b6db,.74);
            case 's' -> MapRaster.mix(base,0xff19305a,.65);
            default -> base;
        };
    }
}
