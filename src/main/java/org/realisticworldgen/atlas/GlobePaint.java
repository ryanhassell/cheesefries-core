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

    // Keep the entire mark clear of the coast, lakes and high relief.
    private static boolean supported(byte[] land,int n,int x,int y,int kind,String[] mark) {
        for(int v=0;v<8;v++) for(int u=0;u<8;u++) if(mark[v].charAt(u)!='.') {
            int ground=at(land,n,x+u,y+v);
            if(ground==2||ground==6||(ground==0)!=(kind==0)) return false;
        }
        return true;
    }

    static int pigment(int kind,int h) {
        return switch(kind) {
            case 0 -> h>=-10?0xff72bfaf:h>=-25?0xff439da4:h>=-52?0xff277d92:h>=-95?0xff205f80:0xff194868;
            case 2 -> 0xff39949a;
            case 3 -> h<55?0xffebc375:0xffd79a5b;
            case 4 -> h<38?0xff7ba865:h<76?0xff639462:0xff4f805a;
            case 5 -> h<55?0xffbcdad6:h<115?0xffdeeadf:0xfffff1d6;
            case 6 -> h<155?0xffbd8959:h<208?0xffa57150:h<260?0xffcca177:h<305?0xffe5cfac:0xfffff1d5;
            default -> h<35?0xffc0ca76:h<76?0xffcfc271:0xffd4a665;
        };
    }

    int decorate(int base,int x,int y,boolean water) {
        byte mark=ink[y*WIDTH+x];
        if(mark==0||mark=='.'||water!=(mark=='f'||mark=='t'||mark=='s')) return base;
        return switch(mark) {
            case 'l' -> 0xfff5d78c;
            case 'g' -> 0xffd49a56;
            case 'r' -> 0xffa85935;
            case 'a' -> 0xffaac368;
            case 'e' -> 0xff488559;
            case 'p' -> 0xff22564c;
            case 'f' -> MapRaster.mix(base,0xffa2dfc9,.57);
            case 't' -> MapRaster.mix(base,0xff57b5bb,.60);
            case 's' -> MapRaster.mix(base,0xff165574,.58);
            default -> base;
        };
    }
}
