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

    // Palette bands match the shelves of the model. The broad painted areas
    // end in pixel steps, with no interpolated colors across a biome edge.
    static int pigment(int kind,int h) {
        if(kind==0) {
            if(h>=-10) return 0xff7cdbb4;
            if(h>=-24) return 0xff42c29f;
            if(h>=-46) return 0xff1f9f91;
            if(h>=-78) return 0xff117c7c;
            if(h>=-124) return 0xff155c6a;
            return 0xff1b4356;
        }
        if(kind==2) return 0xff38b29d;
        if(kind==5) return h<40?0xff9cc9bd:h<95?0xffc5dacc:h<167?0xfff4e9c8:0xfffff3d5;
        if(h>=275) return 0xfffff1c9;
        if(h>=239) return 0xffd4d6c4;
        if(h>=203) return 0xffbc7854;
        if(h>=167) return 0xff9c5443;
        if(h>=131) return 0xffc87c45;
        if(h>=95) return 0xffde9d4e;
        return switch(kind) {
            case 3 -> h<30?0xfff6cf74:h<65?0xffe8ac50:0xffc9803e;
            case 4 -> h<26?0xff69a858:h<58?0xff498c54:0xff356f50;
            default -> h<32?0xffc5cd65:h<64?0xffa7bb55:0xffc6ac4c;
        };
    }

    // The pen has a lit and a shaded stroke per material. Use the climb to
    // the next square only to choose the stroke, never as a smooth gradient.
    static int slope(int kind,int h,int light) {
        if(light==0||kind==0||kind==2) return pigment(kind,h);
        if(kind==5||h>=239) return light>0?0xfffff3d1:0xff88a7ac;
        if(h>=95) {
            if(light>0) return h>=203?0xfff3be76:0xfff4b85c;
            if(h>=167) return 0xff744448;
            return 0xff9d5140;
        }
        if(kind==4) return light>0?0xff83bd55:0xff276452;
        if(kind==3) return light>0?0xffffdf87:0xffdb9347;
        return light>0?0xffdfd36c:0xff839847;
    }

    static int strand(boolean water,boolean sun,int coast) {
        // A golden line of sand with a single contrasting sea-side keyline.
        // A custom coastline swatch always takes precedence on land.
        if(water) return sun?0xff9be8c0:0xff144f59;
        if(coast!=0xfff3e3b5) return coast;
        return sun?0xffffdc72:0xffefad44;
    }

    int decorate(int base,int x,int y,boolean water) {
        byte mark=ink[y*WIDTH+x];
        if(mark==0||mark=='.'||water!=(mark=='f'||mark=='t'||mark=='s')) return base;
        return switch(mark) {
            case 'l' -> 0xfff5d78c;
            case 'g' -> 0xffd49a56;
            case 'r' -> 0xffa85935;
            case 'a' -> 0xffd8dc65;
            case 'e' -> 0xff4c9957;
            case 'p' -> 0xff174c40;
            case 'f' -> MapRaster.mix(base,0xffc9f5cf,.82);
            case 't' -> MapRaster.mix(base,0xff66dcb6,.74);
            case 's' -> MapRaster.mix(base,0xff13445a,.65);
            default -> base;
        };
    }
}
