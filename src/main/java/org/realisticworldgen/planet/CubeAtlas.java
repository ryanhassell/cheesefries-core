package org.realisticworldgen.planet;

/** Where the six faces of a CUBE planet sit in Minecraft's block X/Z plane, and how a position that leaves a
 *  face arrives on the next one.
 *
 *  LAYOUT. A cross-shaped net, one square tile of {@code side} blocks per face:
 *  <pre>
 *              col -1   col 0   col 1   col 2
 *     row -1            [ 2 ]                     2 = +Y, the north polar face
 *     row  0   [ 1 ]    [ 4 ]   [ 0 ]   [ 5 ]     the equatorial belt, walking east: -X, +Z, +X, -Z
 *     row +1            [ 3 ]                     3 = -Y, the south polar face
 *  </pre>
 *  Tile (col,row) covers X from col*side-side/2 and Z from row*side-side/2, so face 4 is centred on the origin,
 *  and every tile carries its face in the face's own orientation: u increases east (+X), v south (+Z). This net
 *  was chosen because it needs NO tile rotation. CubeProjection's frames already agree across five of its
 *  edges (1|4, 4|0, 0|5, 2 over 4, 4 over 3), so those five cube edges are ordinary block boundaries — water,
 *  mobs, redstone and structures cross them as they cross any other line.
 *
 *  SEAMS. The other seven cube edges lie on the net's outline. One is the belt closing on itself (5 east to 1
 *  west), a pure translation of four sides exactly like the wrapped plane. The six around the polar tiles turn
 *  the frame: arriving on the far face, a horizontal direction is rotated by a whole number of quarter turns.
 *  All seven are derived below from CubeProjection rather than written out, so the atlas cannot disagree with
 *  the canonical cube the planet model is built on.
 *
 *  OUTSIDE THE NET. Nothing in the plane is empty. A point beyond a tile is read as the ground it would be if
 *  the cube surface were unfolded across that tile's edge — which is isometric, so a player walking toward a
 *  seam sees the neighbouring face continuing ahead exactly as it will be when they arrive. Where two tiles
 *  claim the same outside point, the nearer one wins. The disputed ground is the notch at a cube corner, the
 *  quarter of the plane a cube corner does not have (three faces meet there, not four); no flat layout can
 *  avoid it, and the nearer-tile rule confines its discontinuity to the diagonal running out of the corner.
 *  Beyond a whole belt of four faces from the net, excess distance is reduced modulo that belt, which keeps the
 *  unfolding bounded for coordinates no player can reach without a command.
 *
 *  Pure Java: no Minecraft types, so this is unit tested at every edge and corner and shared by the sampler,
 *  the entity transfer, structure placement and portal folding. */
public final class CubeAtlas {
    private CubeAtlas() {}
    public static final int WEST=0,EAST=1,NORTH=2,SOUTH=3;
    /** Tile column and row of each face. */
    private static final int[] COL={1,-1,0,0,0,2},ROW={0,0,-1,1,0,0};
    /** One side of one face: which face lies across it, which of that face's sides it meets, whether the
     *  coordinate running along the edge reverses, and the quarter turns a horizontal vector takes crossing. */
    public record Edge(int face,int side,int neighbour,int neighbourSide,boolean flipped,int turns) {
        /** True where the neighbouring tile also sits next to this one in the net, so the edge is an ordinary
         *  block boundary rather than a seam that moves an entity. */
        public boolean seamless() {
            if(turns!=0||flipped) return false;
            int dc=side==EAST?1:side==WEST?-1:0,dr=side==SOUTH?1:side==NORTH?-1:0;
            return COL[neighbour]==COL[face]+dc&&ROW[neighbour]==ROW[face]+dr;
        }
    }
    /** Where a position lands: the face it is on, its world X/Z inside that face's tile, and the quarter turns
     *  (0..3, each a yaw increase of 90 degrees) its horizontal frame took on the way. */
    public record Place(int face,double x,double z,int turns) {
        /** A horizontal vector turned from the frame the position left into the frame it arrived in. */
        public double[] rotate(double dx,double dz) {return CubeAtlas.rotate(dx,dz,turns);}
        public float yaw(float yaw) {return yaw+90f*turns;}
    }
    private static final Edge[][] EDGES=new Edge[6][4];
    static {
        for(int f=0;f<6;f++) for(int s=0;s<4;s++) EDGES[f][s]=derive(f,s);
    }
    private static Edge derive(int face,int side) {
        Vec3 normal=CubeProjection.direction(face,0,0),right=CubeProjection.tangent(face,1,0),down=CubeProjection.tangent(face,0,1);
        Vec3 outward=switch(side) {case WEST->right.scale(-1);case EAST->right;case NORTH->down.scale(-1);default->down;};
        Vec3 along=side==WEST||side==EAST?down:right;
        int neighbour=-1;
        for(int g=0;g<6;g++) if(CubeProjection.direction(g,0,0).dot(outward)>.5) neighbour=g;
        Vec3 nRight=CubeProjection.tangent(neighbour,1,0),nDown=CubeProjection.tangent(neighbour,0,1);
        // The edge lies where the neighbour's coordinate along this face's normal is +-1.
        int neighbourSide=normal.dot(nRight)>.5?EAST:normal.dot(nRight)<-.5?WEST:normal.dot(nDown)>.5?SOUTH:NORTH;
        Vec3 nAlong=neighbourSide==WEST||neighbourSide==EAST?nDown:nRight;
        boolean flipped=along.dot(nAlong)<0;
        // A horizontal direction leaving across this side must arrive pointing into the neighbour.
        int[] out=direction(side),in=direction(neighbourSide);in[0]=-in[0];in[1]=-in[1];
        int turns=-1;
        for(int t=0;t<4;t++) {double[] r=rotate(out[0],out[1],t);if(r[0]==in[0]&&r[1]==in[1]) turns=t;}
        // The same rotation must carry the along-edge direction onto the neighbour's, with the flip. If it did
        // not, the two frames would differ by a reflection and no rotation of yaw could describe the crossing.
        int[] a=direction(side==WEST||side==EAST?SOUTH:EAST),b=direction(neighbourSide==WEST||neighbourSide==EAST?SOUTH:EAST);
        double[] carried=rotate(a[0],a[1],turns);int sign=flipped?-1:1;
        if(turns<0||carried[0]!=b[0]*sign||carried[1]!=b[1]*sign)
            throw new IllegalStateException("Cube face frames are not related by a rotation at face "+face+" side "+side);
        return new Edge(face,side,neighbour,neighbourSide,flipped,turns);
    }
    /** Unit outward direction of a side in a tile's X/Z frame. */
    private static int[] direction(int side) {
        return switch(side) {case WEST->new int[]{-1,0};case EAST->new int[]{1,0};case NORTH->new int[]{0,-1};default->new int[]{0,1};};
    }
    public static Edge edge(int face,int side) {return EDGES[face][side];}
    /** A horizontal vector after a number of quarter turns, each matching a yaw increase of 90 degrees: Minecraft
     *  faces (-sin yaw, cos yaw), so +90 takes south (0,1) to west (-1,0). Exact, since only signs and swaps. */
    public static double[] rotate(double dx,double dz,int turns) {
        return switch(Math.floorMod(turns,4)) {
            case 0->new double[]{dx,dz};
            case 1->new double[]{-dz,dx};
            case 2->new double[]{-dx,-dz};
            default->new double[]{dz,-dx};
        };
    }
    public static double originX(int side,int face) {return COL[face]*(double)side-side/2;}
    public static double originZ(int side,int face) {return ROW[face]*(double)side-side/2;}
    /** The face whose tile contains this point, or -1 outside the net. Tiles are half-open, like block columns. */
    public static int faceAt(int side,double x,double z) {
        int col=(int)Math.floor((x+side/2)/side),row=(int)Math.floor((z+side/2)/side);
        if(row==0) return switch(col) {case -1->1;case 0->4;case 1->0;case 2->5;default->-1;};
        return col!=0?-1:row==-1?2:row==1?3:-1;
    }
    /** Chebyshev distance from a point to a face's tile; zero inside it. */
    public static double excess(int side,int face,double x,double z) {
        double lx=x-originX(side,face),lz=z-originZ(side,face);
        return Math.max(Math.max(-lx,lx-side),Math.max(Math.max(-lz,lz-side),0));
    }
    /** The tile nearest a point by Euclidean distance; ties go to the lower face index. */
    public static int nearestFace(int side,double x,double z) {
        int best=0;double bestDistance=Double.POSITIVE_INFINITY;
        for(int f=0;f<6;f++) {
            double lx=x-originX(side,f),lz=z-originZ(side,f);
            double dx=Math.max(Math.max(-lx,lx-side),0),dz=Math.max(Math.max(-lz,lz-side),0);
            double d=dx*dx+dz*dz;
            if(d<bestDistance) {bestDistance=d;best=f;}
        }
        return best;
    }
    /** Canonical position of any point in the plane, reading an outside point from its nearest tile. */
    public static Place fold(int side,double x,double z) {return fold(side,x,z,-1);}
    /** Canonical position of a point read from a given tile: the face it would stand on if the cube surface were
     *  unfolded across that tile's edges. {@code home} is the face an entity last stood on, which is what makes a
     *  crossing near a corner go where the entity was actually heading; -1 falls back to the nearest tile.
     *
     *  Beyond a corner, where a point is past two edges of the same tile at once, the edge it is further past is
     *  crossed first. Both orders reach the same distance from the corner, since each crossing is an isometry, but
     *  they reach different points: within a margin of a corner the choice is a convention, not geometry. */
    public static Place fold(int side,double x,double z,int home) {
        int face=faceAt(side,x,z);
        if(face>=0) return new Place(face,x,z,0);
        face=home>=0?home:nearestFace(side,x,z);
        double lx=x-originX(side,face),lz=z-originZ(side,face),belt=4.0*side;
        if(lx>side+belt) lx=side+(lx-side)%belt;
        if(lx<-belt) lx=-(-lx%belt);
        if(lz>side+belt) lz=side+(lz-side)%belt;
        if(lz<-belt) lz=-(-lz%belt);
        int turns=0;
        for(int step=0;;step++) {
            double ex=Math.max(Math.max(-lx,lx-side),0),ez=Math.max(Math.max(-lz,lz-side),0);
            if(ex==0&&ez==0) break;
            if(step==24) throw new IllegalStateException("Cube unfolding did not terminate at "+x+", "+z);
            Edge e=EDGES[face][ex>=ez?(lx<0?WEST:EAST):(lz<0?NORTH:SOUTH)];
            double depth,along;
            switch(e.side) {
                case WEST->{depth=-lx;along=lz;}
                case EAST->{depth=lx-side;along=lz;}
                case NORTH->{depth=-lz;along=lx;}
                default->{depth=lz-side;along=lx;}
            }
            if(e.flipped) along=side-along;
            switch(e.neighbourSide) {
                case WEST->{lx=depth;lz=along;}
                case EAST->{lx=side-depth;lz=along;}
                case NORTH->{lz=depth;lx=along;}
                default->{lz=side-depth;lx=along;}
            }
            face=e.neighbour;turns+=e.turns;
        }
        return new Place(face,originX(side,face)+lx,originZ(side,face)+lz,Math.floorMod(turns,4));
    }
    /** Where an entity at (x,z) that last stood on face {@code home} must be carried this tick, or null if it
     *  stays. It stays while inside any tile, and while within {@code margin} of its home tile: without the
     *  margin, an entity standing on a seam would be carried back and forth every tick. */
    public static Place transfer(int side,double x,double z,int home,double margin) {
        if(faceAt(side,x,z)>=0) return null;
        int face=home>=0?home:nearestFace(side,x,z);
        if(excess(side,face,x,z)<=margin) return null;
        return fold(side,x,z,face);
    }
    /** Face coordinates of the block column whose north-west corner is (x,z) — the planet sampler's entry point.
     *
     *  Outside the net it is the column's CENTRE that is unfolded, not its corner. Across a flipped edge the
     *  unfolding reverses a coordinate, which maps a column's west corner onto its neighbour's east corner; read
     *  from corners, every column beyond such a seam would show the ground one block to the side of the column a
     *  player actually lands in. Centres map to centres, so the ground beyond a seam is the same column, bit for
     *  bit, that an entity crossing there stands on. Inside a tile nothing is unfolded and the corner is read
     *  directly, so interior sampling is exactly continuous. */
    public static CubeProjection.FacePoint column(int side,double x,double z) {
        int face=faceAt(side,x,z);double cx=x,cz=z;
        if(face<0) {
            Place p=fold(side,x+.5,z+.5);
            face=p.face();cx=p.x()-.5;cz=p.z()-.5;
        }
        return new CubeProjection.FacePoint(face,(cx-originX(side,face))*2/side-1,(cz-originZ(side,face))*2/side-1);
    }
    /** Face coordinates of the CENTRE of the block column whose north-west corner is (x,z), inside a tile and past
     *  one alike — the planet sampler's entry point on a seamless cube (R226).
     *
     *  {@link #column} reads a column's corner inside a tile. That is exact across an ordinary block boundary, but
     *  a seam turns the far face 90 or 180 degrees, and a turned corner is a different corner: the two real faces
     *  either side of a rotated edge would sample points a block apart along the edge, which shows as a step of
     *  about a block times the slope. Centres map to centres under every seam's rotation, so sampling centres
     *  everywhere makes the ground either side of every edge meet. {@link #column} is unchanged for its callers. */
    public static CubeProjection.FacePoint columnCentre(int side,double x,double z) {
        double cx=x+.5,cz=z+.5;
        int face=faceAt(side,cx,cz);
        if(face<0) {
            Place p=fold(side,cx,cz);
            face=p.face();cx=p.x();cz=p.z();
        }
        return new CubeProjection.FacePoint(face,(cx-originX(side,face))*2/side-1,(cz-originZ(side,face))*2/side-1);
    }
    /** World X/Z of face coordinates, the inverse of {@link #column} inside the net. */
    public static double[] world(int side,int face,double u,double v) {
        return new double[]{originX(side,face)+(u+1)*side/2,originZ(side,face)+(v+1)*side/2};
    }
    /** True if every block of an X/Z box lies inside the net's tiles. A box that reaches past a seam, or sits
     *  outside the net altogether, is false: what it contains past the seam would not exist where the seam
     *  leads, so a structure built there would be cut in half by a player's crossing. */
    public static boolean containsBox(int side,int minX,int minZ,int maxX,int maxZ) {
        int c0=Math.floorDiv(minX+side/2,side),c1=Math.floorDiv(maxX+side/2,side);
        int r0=Math.floorDiv(minZ+side/2,side),r1=Math.floorDiv(maxZ+side/2,side);
        for(int r=r0;r<=r1;r++) for(int c=c0;c<=c1;c++)
            if(faceAt(side,c*(double)side,r*(double)side)<0) return false;
        return true;
    }
}
