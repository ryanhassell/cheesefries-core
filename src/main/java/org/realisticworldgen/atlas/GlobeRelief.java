package org.realisticworldgen.atlas;

import java.util.ArrayList;
import org.realisticworldgen.planet.CubeProjection;
import org.realisticworldgen.planet.Vec3;

/** The relief chart's mountains. A radial mesh shares exact edge vertices on
 * all six faces, including at the poles where a longitude grid would pinch.
 * Only tiles containing raised cells need to be drawn or tested for hits. */
final class GlobeRelief {
    private static final int N=128, STRIDE=N+1, TILE=8;
    private static final double STEP=2./N;
    private static final Vec3 SUN=new Vec3(-.45,.82,.35).normalized();
    private static volatile GlobeRelief last;
    private final GlobeChart chart;
    private final double amount;
    private final Vec3[] points;
    private final Tile[] tiles;
    // One bit for each affected quad in an 8 by 8 tile.
    private record Tile(int face,int start,long cells,Vec3 center,double radius) {}

    static GlobeRelief of(GlobeChart chart,double amount) {
        var mesh=last;
        if(mesh==null||mesh.chart!=chart||mesh.amount!=amount)
            last=mesh=new GlobeRelief(chart,amount);
        return mesh;
    }

    private GlobeRelief(GlobeChart chart,double amount) {
        this.chart=chart;this.amount=amount;
        if(amount==0||!hasHighGround()) {
            points=new Vec3[0];tiles=new Tile[0];
            return;
        }
        points=new Vec3[6*STRIDE*STRIDE];
        var patches=new ArrayList<Tile>();
        boolean[] raised=new boolean[STRIDE*STRIDE];
        for(int face=0;face<6;face++) {
            Vec3 normal=MapProjection.faceNormal(face);
            int start=face*STRIDE*STRIDE;
            for(int y=0;y<=N;y++) for(int x=0;x<=N;x++) {
                int i=y*STRIDE+x;
                Vec3 base=normal.add(CubeProjection.tangent(face,x*STEP-1,y*STEP-1));
                double lift=elevation(base);
                raised[i]=lift>0;
                points[start+i]=base.scale(1+lift);
            }
            for(int y=0;y<N;y+=TILE) for(int x=0;x<N;x+=TILE) {
                int offset=y*STRIDE+x;
                long cells=0;
                for(int j=0;j<TILE;j++) for(int i=0;i<TILE;i++) {
                    int a=offset+j*STRIDE+i;
                    if(raised[a]||raised[a+1]||raised[a+STRIDE]||raised[a+STRIDE+1])
                        cells|=1L<<(j*TILE+i);
                }
                if(cells==0) continue;
                int first=start+offset;
                Vec3 center=points[first+TILE/2*(STRIDE+1)];
                double r2=0;
                for(int j=0;j<=TILE;j++) for(int i=0;i<=TILE;i++) {
                    var d=points[first+j*STRIDE+i].subtract(center);
                    r2=Math.max(r2,d.dot(d));
                }
                patches.add(new Tile(face,first,cells,center,Math.sqrt(r2)+1e-9));
            }
        }
        tiles=patches.toArray(Tile[]::new);
    }

    private boolean hasHighGround() {
        for(int i=0;i<chart.land().length;i++) if(rise(i)>0) return true;
        return false;
    }
    private double rise(int i) {
        int kind=chart.land()[i];
        if(kind==0||kind==2) return 0;
        return Math.clamp((chart.height()[i]-chart.sea()-85)*.00048,0,.09);
    }
    private double elevation(Vec3 v) {
        int n=chart.size();
        double x=(.5+Math.atan2(v.x(),v.z())/(2*Math.PI))*n-.5;
        double y=(.5-Math.atan2(v.y(),Math.sqrt(v.x()*v.x()+v.z()*v.z()))/Math.PI)*n-.5;
        int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
        double tx=x-ix,ty=y-iy;
        int l=ix<0?chart.wrapped()?n-1:0:ix,r=ix+1<n?ix+1:chart.wrapped()?0:n-1;
        int t=Math.max(0,iy)*n,b=Math.min(n-1,iy+1)*n;
        double north=rise(t+l)*(1-tx)+rise(t+r)*tx;
        double south=rise(b+l)*(1-tx)+rise(b+r)*tx;
        return Math.min(.17,amount*(north*(1-ty)+south*ty));
    }

    /** Intersect the marker's radial line with the very triangle under it.
     * Interpolating the radius in face coordinates would miss steep slopes. */
    Vec3 point(Vec3 direction) {
        if(tiles.length==0) return MapProjection.onCube(direction,0);
        var f=CubeProjection.project(direction);
        double u=(f.u()+1)/STEP,v=(f.v()+1)/STEP;
        int x=Math.min(N-1,(int)u),y=Math.min(N-1,(int)v);
        int i=(f.face()*STRIDE+y)*STRIDE+x;
        Vec3 a=points[i],b=points[i+(u-x>=v-y?1:STRIDE)],c=points[i+STRIDE+1];
        Vec3 normal=b.subtract(a).cross(c.subtract(a));
        return direction.scale(normal.dot(a)/normal.dot(direction));
    }

    /** Frontmost chart surface on a unit camera ray, starting with the
     * underlying cube distance (or infinity for a ray outside its outline). */
    double hit(Vec3 origin,Vec3 direction,double nearest) {
        for(Tile tile:tiles) {
            Vec3 delta=tile.center.subtract(origin);
            double along=delta.dot(direction);
            if(along-tile.radius>nearest||delta.dot(delta)-along*along>tile.radius*tile.radius) continue;
            for(long cells=tile.cells;cells!=0;cells&=cells-1) {
                int cell=Long.numberOfTrailingZeros(cells);
                int a=tile.start+cell/TILE*STRIDE+cell%TILE;
                nearest=hit(origin,direction,points[a],points[a+1],points[a+STRIDE+1],nearest);
                nearest=hit(origin,direction,points[a],points[a+STRIDE+1],points[a+STRIDE],nearest);
            }
        }
        return nearest;
    }

    private static double hit(Vec3 origin,Vec3 direction,Vec3 a,Vec3 b,Vec3 c,double nearest) {
        Vec3 ab=b.subtract(a),ac=c.subtract(a),p=direction.cross(ac);
        double det=ab.dot(p);
        // Chart frames have +v down, so clockwise triangles face the eye.
        if(det>=-1e-15) return nearest;
        Vec3 delta=origin.subtract(a);
        double u=delta.dot(p)/det;
        if(u< -1e-9||u>1+1e-9) return nearest;
        Vec3 q=delta.cross(ab);
        double v=direction.dot(q)/det;
        if(v< -1e-9||u+v>1+1e-9) return nearest;
        double t=ac.dot(q)/det;
        return t>=0&&t<nearest?t:nearest;
    }

    void draw(MapRaster.Camera camera,GlobeChartInk ink,int size,int[] pixels,double[] depth) {
        if(tiles.length==0) return;
        var view=new View(camera,ink,size,pixels,depth);
        for(Tile tile:tiles) view.draw(tile,points);
    }

    /** Scratch space for one projected tile. Project each vertex once, then
     * recover the geographic direction of each fragment from its depth. */
    private static final class View {
        private static final int ROW=TILE+1;
        final double[] x=new double[ROW*ROW],y=new double[ROW*ROW],z=new double[ROW*ROW];
        final Vec3 right,down,eye;
        final double scale;
        final boolean shaded;
        final GlobeChartInk ink;
        final int size;
        final int[] pixels;
        final double[] depth;

        View(MapRaster.Camera camera,GlobeChartInk ink,int size,int[] pixels,double[] depth) {
            this.ink=ink;this.size=size;this.pixels=pixels;this.depth=depth;
            right=MapCamera.unrotate(new Vec3(1,0,0),camera.yaw(),camera.pitch());
            down=MapCamera.unrotate(new Vec3(0,-1,0),camera.yaw(),camera.pitch());
            eye=MapCamera.unrotate(new Vec3(0,0,1),camera.yaw(),camera.pitch());
            scale=size*MapCamera.GLOBE_SCALE*camera.zoom();
            shaded=camera.style().hillshade();
        }

        void draw(Tile tile,Vec3[] points) {
            double limit=size*.5/scale+tile.radius;
            if(Math.abs(tile.center.dot(right))>limit||Math.abs(tile.center.dot(down))>limit) return;
            for(int j=0;j<=TILE;j++) for(int i=0;i<=TILE;i++) {
                int k=j*ROW+i;
                Vec3 p=points[tile.start+j*STRIDE+i];
                x[k]=size*.5+p.dot(right)*scale;
                y[k]=size*.5+p.dot(down)*scale;
                z[k]=p.dot(eye);
            }
            Vec3 normal=MapProjection.faceNormal(tile.face);
            for(long cells=tile.cells;cells!=0;cells&=cells-1) {
                int cell=Long.numberOfTrailingZeros(cells);
                int a=cell/TILE*ROW+cell%TILE,i=tile.start+cell/TILE*STRIDE+cell%TILE;
                triangle(tile.face,normal,a,a+1,a+ROW+1,points[i],points[i+1],points[i+STRIDE+1]);
                triangle(tile.face,normal,a,a+ROW+1,a+ROW,points[i],points[i+STRIDE+1],points[i+STRIDE]);
            }
        }

        void triangle(int face,Vec3 normal,int a,int b,int c,Vec3 pa,Vec3 pb,Vec3 pc) {
            double bx=x[b]-x[a],by=y[b]-y[a],cx=x[c]-x[a],cy=y[c]-y[a];
            double area=bx*cy-by*cx;
            if(area<=1e-11) return;
            int x0=Math.max(0,(int)Math.ceil(Math.min(x[a],Math.min(x[b],x[c]))-.500000001));
            int x1=Math.min(size-1,(int)Math.floor(Math.max(x[a],Math.max(x[b],x[c]))-.499999999));
            int y0=Math.max(0,(int)Math.ceil(Math.min(y[a],Math.min(y[b],y[c]))-.500000001));
            int y1=Math.min(size-1,(int)Math.floor(Math.max(y[a],Math.max(y[b],y[c]))-.499999999));
            if(x0>x1||y0>y1) return;
            double light=1;
            if(shaded) {
                Vec3 slope=pc.subtract(pa).cross(pb.subtract(pa)).normalized();
                light+=Math.clamp(.34*(slope.dot(SUN)-normal.dot(SUN)),-.26,.15);
            }
            double inv=1/area,dzB=z[b]-z[a],dzC=z[c]-z[a];
            for(int py=y0;py<=y1;py++) {
                double dy=py+.5-y[a],sy=(py+.5-size*.5)/scale;
                for(int px=x0;px<=x1;px++) {
                    double dx=px+.5-x[a];
                    double wb=(dx*cy-dy*cx)*inv,wc=(dy*bx-dx*by)*inv;
                    if(wb< -1e-9||wc< -1e-9||wb+wc>1+1e-9) continue;
                    double d=z[a]+wb*dzB+wc*dzC;
                    int at=py*size+px;
                    if(d<=depth[at]+1e-11) continue;
                    double sx=(px+.5-size*.5)/scale;
                    int color=ink.paint(right.x()*sx+down.x()*sy+eye.x()*d,
                            right.y()*sx+down.y()*sy+eye.y()*d,
                            right.z()*sx+down.z()*sy+eye.z()*d,face);
                    depth[at]=d;
                    pixels[at]=shaded?MapRaster.shade(color,light):color;
                }
            }
        }
    }
}
