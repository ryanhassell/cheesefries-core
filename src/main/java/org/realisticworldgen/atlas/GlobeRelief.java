package org.realisticworldgen.atlas;

import java.util.ArrayList;
import java.util.Arrays;
import org.realisticworldgen.planet.CubeProjection;
import org.realisticworldgen.planet.Vec3;

/** The relief chart's mountains. A radial mesh shares exact edge vertices on
 * all six faces, including at the poles where a longitude grid would pinch.
 * Only tiles containing raised cells need to be drawn or tested for hits. */
final class GlobeRelief {
    // Each sample supports a level cap. A narrow sloping riser between
    // adjacent caps keeps every surface point uniquely selectable by a ray
    // from the planet centre. Half caps match exactly across cube edges.
    private static final int STEPS=64, N=2*STEPS+1, STRIDE=N+1, TILE=8;
    private static final double[] GRID=new double[STRIDE];
    private static final double[] LIGHT={1,1.11,.86,.70};
    static {
        for(int i=0;i<=STEPS;i++) {
            double center=2.*i/STEPS-1,half=.75/STEPS;
            GRID[2*i]=Math.max(-1,center-half);
            GRID[2*i+1]=Math.min(1,center+half);
        }
    }
    private static final Vec3 SUN=new Vec3(-.45,.82,.35).normalized();
    private static volatile GlobeRelief last;
    private final GlobeChart chart;
    private final double amount;
    private final Vec3[] points;
    private final byte[] tones,levels;
    private final Tile[] tiles;
    // Only the first tile in a run has a bound. Drawing keeps the original tile array.
    private final Run[] runs;
    private record Run(int end,Vec3 center,double radius) {}
    // One bit for each affected quad in an 8 by 8 tile.
    private record Tile(int face,int start,int width,int height,long cells,Vec3 center,double radius) {}

    static GlobeRelief of(GlobeChart chart,double amount) {
        var mesh=last;
        if(mesh==null||mesh.chart!=chart||mesh.amount!=amount)
            last=mesh=new GlobeRelief(chart,amount);
        return mesh;
    }

    private GlobeRelief(GlobeChart chart,double amount) {
        this.chart=chart;this.amount=amount;
        if(amount==0||!hasHighGround()) {
            points=new Vec3[0];tones=levels=new byte[0];tiles=new Tile[0];runs=new Run[0];
            return;
        }
        points=new Vec3[6*STRIDE*STRIDE];
        tones=new byte[points.length];
        levels=new byte[points.length];
        var patches=new ArrayList<Tile>();
        boolean[] raised=new boolean[STRIDE*STRIDE];
        for(int face=0;face<6;face++) {
            Vec3 normal=MapProjection.faceNormal(face);
            int start=face*STRIDE*STRIDE;
            for(int row=0;row<=STEPS;row++) for(int col=0;col<=STEPS;col++) {
                var center=normal.add(CubeProjection.tangent(face,2.*col/STEPS-1,2.*row/STEPS-1));
                int level=elevation(center);
                // A cube corner is sqrt(3) times as far from the origin as a
                // face centre. Keep the radial travel of each cap centre equal
                // and its four corners on the same plane.
                double lift=level*Math.min(.17,.09*amount)/(6*Math.sqrt(center.dot(center)));
                for(int y=2*row;y<=2*row+1;y++) for(int x=2*col;x<=2*col+1;x++) {
                    int i=y*STRIDE+x;
                    Vec3 base=normal.add(CubeProjection.tangent(face,GRID[x],GRID[y]));
                    raised[i]=level>0;
                    levels[start+i]=(byte)level;
                    points[start+i]=base.scale(1+lift);
                }
            }
            for(int y=0;y<N;y+=TILE) for(int x=0;x<N;x+=TILE) {
                int offset=y*STRIDE+x,w=Math.min(TILE,N-x),h=Math.min(TILE,N-y);
                long cells=0;
                for(int j=0;j<h;j++) for(int i=0;i<w;i++) {
                    int a=offset+j*STRIDE+i;
                    if(raised[a]||raised[a+1]||raised[a+STRIDE]||raised[a+STRIDE+1]) {
                        int k=start+a;
                        if(levels[k]!=levels[k+1]||levels[k]!=levels[k+STRIDE]||levels[k]!=levels[k+STRIDE+1])
                            tones[k]=tone(k,normal);
                        cells|=1L<<(j*TILE+i);
                    }
                }
                if(cells==0) continue;
                int first=start+offset;
                Vec3 center=points[first+h/2*STRIDE+w/2];
                double r2=0;
                for(int j=0;j<=h;j++) for(int i=0;i<=w;i++) {
                    var d=points[first+j*STRIDE+i].subtract(center);
                    r2=Math.max(r2,d.dot(d));
                }
                patches.add(new Tile(face,first,w,h,cells,center,Math.sqrt(r2)+1e-9));
            }
        }
        tiles=patches.toArray(Tile[]::new);
        runs=new Run[tiles.length];
        // Bound by half a face row rounded up, including gaps. The second
        // run can cover eight full tiles plus the one-quad edge tile.
        for(int first=0,end;first<tiles.length;first=end) {
            Tile a=tiles[first];
            end=first+1;
            while(end<tiles.length&&tiles[end].start/STRIDE==a.start/STRIDE
                    &&tiles[end].start-a.start+tiles[end].width<=(N+1)/2) end++;
            if(end==first+1) continue;
            Vec3 center=a.center.add(tiles[end-1].center).scale(.5);
            double radius=0;
            for(int i=first;i<end;i++) {
                Vec3 d=tiles[i].center.subtract(center);
                radius=Math.max(radius,Math.sqrt(d.dot(d))+tiles[i].radius);
            }
            runs[first]=new Run(end,center,radius+1e-8);
        }
    }

    // The cross product of the diagonals gives one area-weighted normal
    // for the entire quad. Never cut a painted terrace into two shades.
    private byte tone(int i,Vec3 normal) {
        Vec3 ac=points[i+STRIDE+1].subtract(points[i]);
        Vec3 bd=points[i+STRIDE].subtract(points[i+1]);
        Vec3 slope=bd.cross(ac).normalized();
        double up=slope.dot(normal);
        if(up>.999999) return 0;
        double sun=slope.dot(SUN)-up*normal.dot(SUN);
        return (byte)(sun>.20?1:sun<-.23?3:2);
    }

    private boolean hasHighGround() {
        for(int i=0;i<chart.land().length;i++) if(rise(i)>=10) return true;
        return false;
    }
    private double rise(int i) {
        int kind=chart.land()[i];
        if(kind==0||kind==2) return 0;
        return Math.clamp(chart.height()[i]-chart.sea()-85,0,215);
    }
    private double sample(double vx,double vy,double vz) {
        var g=MapProjection.geographic(vx,vy,vz);
        vx=g.x();vy=g.y();vz=g.z();
        int n=chart.size();
        double x=(.5+Math.atan2(vx,vz)/(2*Math.PI))*n-.5;
        double y=(.5-Math.atan2(vy,Math.sqrt(vx*vx+vz*vz))/Math.PI)*n-.5;
        int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
        double tx=x-ix,ty=y-iy;
        int l=ix<0?chart.wrapped()?n-1:0:ix,r=ix+1<n?ix+1:chart.wrapped()?0:n-1;
        int t=Math.max(0,iy)*n,b=Math.min(n-1,iy+1)*n;
        if(rise((ty<.5?t:b)+(tx<.5?l:r))==0) return 0;
        double north=rise(t+l)*(1-tx)+rise(t+r)*tx;
        double south=rise(b+l)*(1-tx)+rise(b+r)*tx;
        return north*(1-ty)+south*ty;
    }
    private int elevation(Vec3 v) {
        double x=v.x(),y=v.y(),z=v.z(),peak=sample(x,y,z);
        if(peak==0) return 0;
        // Filter in object space before snapping the contours so the
        // footprint is identical on both sides of a fold, even near a pole.
        double d=2./STEPS;
        double h=.4*peak+.1*(sample(x-d,y,z)+sample(x+d,y,z)
                +sample(x,y-d,z)+sample(x,y+d,z)+sample(x,y,z-d)+sample(x,y,z+d));
        // Six steps from 95 to 275 metres above sea level. Keep a flat
        // field exactly on a contour together despite interpolation error.
        int band=Math.min(6,(int)((h+26+1e-9)/36));
        return band;
    }

    private static int interval(double axis) {
        int i=Arrays.binarySearch(GRID,axis);
        return Math.clamp(i<0?-i-2:i,0,N-1);
    }

    /** Intersect the marker's radial line with the very triangle under it.
     * Interpolating the radius in face coordinates would miss steep slopes. */
    Vec3 point(Vec3 direction) {
        if(tiles.length==0) return MapProjection.onCube(direction,0);
        var f=CubeProjection.project(direction);
        int x=interval(f.u()),y=interval(f.v());
        double u=(f.u()-GRID[x])/(GRID[x+1]-GRID[x]);
        double v=(f.v()-GRID[y])/(GRID[y+1]-GRID[y]);
        int i=(f.face()*STRIDE+y)*STRIDE+x;
        Vec3 a=points[i],b=points[i+(u>=v?1:STRIDE)],c=points[i+STRIDE+1];
        Vec3 normal=b.subtract(a).cross(c.subtract(a));
        return direction.scale(normal.dot(a)/normal.dot(direction));
    }

    /** Frontmost chart surface on a unit camera ray, starting with the
     * underlying cube distance (or infinity for a ray outside its outline). */
    double hit(Vec3 origin,Vec3 direction,double nearest) {
        if(tiles.length==0) return nearest;
        // Limit the extra bounding test to ordinary unit camera rays near the
        // globe, where roundoff in the squared distances fits the run padding.
        return hit(origin,direction,nearest,origin.dot(origin)<=64&&Math.abs(direction.dot(direction)-1)<1e-12);
    }

    private static boolean misses(Vec3 origin,Vec3 direction,double nearest,Vec3 center,double radius) {
        double x=center.x()-origin.x(),y=center.y()-origin.y(),z=center.z()-origin.z();
        double along=x*direction.x()+y*direction.y()+z*direction.z();
        return along-radius>nearest||x*x+y*y+z*z-along*along>radius*radius;
    }

    double hit(Vec3 origin,Vec3 direction,double nearest,boolean grouped) {
        for(int i=0;i<tiles.length;) {
            int end=tiles.length;
            if(grouped) {
                Run run=runs[i];
                if(run!=null&&misses(origin,direction,nearest,run.center,run.radius)) {
                    i=run.end;
                    continue;
                }
                end=run==null?i+1:run.end;
            }
            // No interior tile starts another run. Keep nearest updates in tile order.
            for(;i<end;i++) {
                Tile tile=tiles[i];
                if(misses(origin,direction,nearest,tile.center,tile.radius)) continue;
                for(long cells=tile.cells;cells!=0;cells&=cells-1) {
                    int cell=Long.numberOfTrailingZeros(cells);
                    int a=tile.start+cell/TILE*STRIDE+cell%TILE;
                    nearest=hit(origin,direction,points[a],points[a+1],points[a+STRIDE+1],nearest);
                    nearest=hit(origin,direction,points[a],points[a+STRIDE+1],points[a+STRIDE],nearest);
                }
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
        for(Tile tile:tiles) view.draw(tile,points,tones,levels);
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

        void draw(Tile tile,Vec3[] points,byte[] tones,byte[] levels) {
            double limit=size*.5/scale+tile.radius;
            if(Math.abs(tile.center.dot(right))>limit||Math.abs(tile.center.dot(down))>limit) return;
            for(int j=0;j<=tile.height;j++) for(int i=0;i<=tile.width;i++) {
                int k=j*ROW+i;
                Vec3 p=points[tile.start+j*STRIDE+i];
                x[k]=size*.5+p.dot(right)*scale;
                y[k]=size*.5+p.dot(down)*scale;
                z[k]=p.dot(eye);
            }
            for(long cells=tile.cells;cells!=0;cells&=cells-1) {
                int cell=Long.numberOfTrailingZeros(cells);
                int a=cell/TILE*ROW+cell%TILE,i=tile.start+cell/TILE*STRIDE+cell%TILE;
                double light=shaded?LIGHT[tones[i]]:1;
                triangle(tile.face,a,a+1,a+ROW+1,light,levels[i],levels[i+1],levels[i+STRIDE+1]);
                triangle(tile.face,a,a+ROW+1,a+ROW,light,levels[i],levels[i+STRIDE+1],levels[i+STRIDE]);
            }
        }

        void triangle(int face,int a,int b,int c,double light,int hA,int hB,int hC) {
            // A cell can contain a flat triangle next to a riser. Use the
            // triangle's actual vertex heights, never a lighting threshold.
            boolean wall=hA!=hB||hA!=hC;
            double bx=x[b]-x[a],by=y[b]-y[a],cx=x[c]-x[a],cy=y[c]-y[a];
            double area=bx*cy-by*cx;
            if(area<=1e-11) return;
            int x0=Math.max(0,(int)Math.ceil(Math.min(x[a],Math.min(x[b],x[c]))-.500000001));
            int x1=Math.min(size-1,(int)Math.floor(Math.max(x[a],Math.max(x[b],x[c]))-.499999999));
            int y0=Math.max(0,(int)Math.ceil(Math.min(y[a],Math.min(y[b],y[c]))-.500000001));
            int y1=Math.min(size-1,(int)Math.floor(Math.max(y[a],Math.max(y[b],y[c]))-.499999999));
            if(x0>x1||y0>y1) return;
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
                    double wx=right.x()*sx+down.x()*sy+eye.x()*d;
                    double wy=right.y()*sx+down.y()*sy+eye.y()*d;
                    double wz=right.z()*sx+down.z()*sy+eye.z()*d;
                    int color=wall?ink.cliff(wx,wy,wz,face,hA+wb*(hB-hA)+wc*(hC-hA))
                            :ink.top(wx,wy,wz,face,hA);
                    depth[at]=d;
                    pixels[at]=light==1?color:MapRaster.shade(color,light);
                }
            }
        }
    }
}
