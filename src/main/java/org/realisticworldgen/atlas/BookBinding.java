package org.realisticworldgen.atlas;

/** Shared layout for the Atlas and Fauna Minecraftia. Each leaf stretches separately,
 * so even a very wide chart has the same corner guards, gutter and stitched binding. */
public final class BookBinding {
    private BookBinding() {}
    public static final int WIDTH=64, HEIGHT=40;
    public static final String TEXTURE="textures/gui/field_binding.png";

    @FunctionalInterface
    public interface Paint {
        void blit(int x,int y,int w,int h,int u,int v,int sw,int sh);
    }

    public static void spread(Paint draw,int left,int top,int spine,int right,int bottom,int scale) {
        int[] u={0,18,21,43,46,WIDTH};
        int[] v={0,19,21,HEIGHT};
        int[] x={left,left+18*scale,spine-11*scale,spine+11*scale,right-18*scale,right};
        int[] y={top,top+19*scale,bottom-19*scale,bottom};
        for(int row=0;row<3;row++) for(int col=0;col<5;col++) {
            if(row==1&&col==2) {
                // Repeat the two short sections of actual thread down long folds.
                // The plain strip between them absorbs the remaining stretch.
                int full=y[2]-y[1],last=y[1];
                int stitches=full/(36*scale);
                for(int i=1;i<=stitches;i++) {
                    int start=y[1]+i*full/(stitches+1)-4*scale;
                    draw.blit(x[col],last,22*scale,start-last,21,19,22,2);
                    draw.blit(x[col],start,22*scale,8*scale,21,i%2==0?13:19,22,8);
                    last=start+8*scale;
                }
                draw.blit(x[col],last,22*scale,y[2]-last,21,19,22,2);
                continue;
            }
            draw.blit(x[col],y[row],x[col+1]-x[col],y[row+1]-y[row],
                    u[col],v[row],u[col+1]-u[col],v[row+1]-v[row]);
        }
    }
}
