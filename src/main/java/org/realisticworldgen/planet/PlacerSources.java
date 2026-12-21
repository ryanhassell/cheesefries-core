package org.realisticworldgen.planet;

import java.util.function.IntFunction;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;

/** Conservative evidence from the actual body shapes. A missed probe can lose a
 *  trail. A district, barren pipe, gangue hit or failed host cannot create one.
 *  This is pre-carving geology. Only the chunk pass can inspect replaced blocks. */
final class PlacerSources implements PlacerTransport.Sources {
    @FunctionalInterface interface Slot {
        Deposit site(Type type,int tx,int tz,int i,int j,int cell);
    }
    @FunctionalInterface interface Ground {
        boolean accepts(Deposit d,int x,int y,int z);
    }
    @FunctionalInterface interface Contact {
        Deposit ruby(int tx,int tz);
    }

    private final PlanetGrid grid;
    private final Deposit[] anchors;
    private final IntFunction<Geology.Province> rock;
    private final Contact contact;
    private final Slot slot;
    private final Ground ground;

    PlacerSources(PlanetGrid grid,Deposit[] anchors,IntFunction<Geology.Province> rock,
                  Slot slot,Ground ground,Contact contact) {
        this.grid=grid;
        this.anchors=anchors;
        this.rock=rock;
        this.slot=slot;
        this.ground=ground;
        this.contact=contact;
    }

    @Override public int grade(Ore ore,int cell) {
        return switch(ore) {
            case GOLD -> {
                int primary=find(Type.GOLD_LODE,ore,cell);
                yield primary>0?primary:find(Type.EPITHERMAL_GOLD,ore,cell);
            }
            case SILVER -> find(Type.EPITHERMAL_GOLD,ore,cell);
            case DIAMOND -> find(Type.KIMBERLITE_PIPE,ore,cell);
            case TIN -> find(Type.GREISEN_TIN,ore,cell);
            case PLATINUM -> find(Type.REEF_PLATINUM,ore,cell);
            case RUBY -> ruby(cell);
            case SAPPHIRE -> find(Type.BASALT_SAPPHIRE,ore,cell);
            default -> 0;
        };
    }

    private int ruby(int cell) {
        int grade=find(Type.MARBLE_RUBY,Ore.RUBY,cell);
        if(grade>0) return grade;
        // A lens in the marble ring may be in a neighbouring tile. The farthest
        // centre is (90+40+30+.75*60)*1.13 < 232 blocks from the intrusion.
        double[] at=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        double half=Math.min(512,grid.config.cellWidth()*.5)+256;
        int tx0=(int)Math.floor((at[0]-half)/Deposits.TILE),tx1=(int)Math.ceil((at[0]+half)/Deposits.TILE);
        int tz0=(int)Math.floor((at[1]-half)/Deposits.TILE),tz1=(int)Math.ceil((at[1]+half)/Deposits.TILE);
        for(int tz=tz0;tz<tz1;tz++) for(int tx=tx0;tx<tx1;tx++) {
            if(!home(tx,tz)) continue;
            var d=contact.ruby(tx,tz);
            if(d!=null&&grade(d,Ore.RUBY,cell)>0) return 255;
        }
        return 0;
    }

    private boolean home(int tx,int tz) {
        if(grid.config.topology()!=PlanetConfig.Topology.WRAPPED) return true;
        int tiles=grid.config.side()/Deposits.TILE;
        return tx+tiles/2>=0&&tz+tiles/2>=0&&tx+tiles/2<tiles&&tz+tiles/2<tiles;
    }

    // The guarantee can be promoted outside its usual province. It lives outside
    // the random tile cache and must pass the same physical ore test.
    private int find(Type type,Ore ore,int cell) {
        Deposit a=anchors[type.ore.ordinal()];
        int best=a!=null&&a.type==type&&owns(grid,cell,a.x,a.z)?grade(a,ore,cell):0;
        if(best==255||!type.hosts.contains(rock.apply(cell))) return best;

        // All placer types have a 256 or 512 block slot on the 512 block lattice.
        // Include every intersecting slot at all presets, including negative tiles.
        // On custom giant cells take a central kilometre instead of a tile census.
        int step=type.spacing,n=Deposits.TILE/step;
        double[] at=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        double half=Math.min(512,grid.config.cellWidth()*.5);
        int x0=(int)Math.floor((at[0]-half)/step),x1=(int)Math.ceil((at[0]+half)/step);
        int z0=(int)Math.floor((at[1]-half)/step),z1=(int)Math.ceil((at[1]+half)/step);
        for(int z=z0;z<z1;z++) for(int x=x0;x<x1;x++) {
            int tx=Math.floorDiv(x,n),tz=Math.floorDiv(z,n);
            if(!home(tx,tz)) continue;
            var d=slot.site(type,tx,tz,Math.floorMod(x,n),Math.floorMod(z,n),cell);
            if(d==null) continue;
            best=Math.max(best,grade(d,ore,cell));
            if(best==255||best>0&&type==Type.EPITHERMAL_GOLD) return best;
        }
        return best;
    }

    // grid.cellAt also accepts clamped or folded off-map positions. Such a copy
    // cannot supply an edge cell. Use the very same integer column as make().
    static boolean owns(PlanetGrid grid,int cell,double x,double z) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z),side=grid.config.side();
        if(grid.config.topology()==PlanetConfig.Topology.CUBE) {
            if(CubeAtlas.faceAt(side,bx+.5,bz+.5)<0) return false;
        } else if(bx< -side/2||bz< -side/2||bx>=side-side/2||bz>=side-side/2) return false;
        return grid.cellAt(bx,bz)==cell;
    }

    private int grade(Deposit d,Ore ore,int cell) {
        if(!owns(grid,cell,d.x,d.z)) return 0;
        var probe=new Probe(d,cell);
        if(!probe.find(Part.ORE)) return 0;
        // A secondary silver site needs both metals on this same vein.
        if(ore==Ore.SILVER&&!probe.find(Part.SECOND)) return 0;
        return switch(d.type) {
            case EPITHERMAL_GOLD -> 179; // old 0.7 weight
            case KIMBERLITE_PIPE -> (int)Math.round(255*Math.min(1,.5+50*d.c));
            default -> 255;
        };
    }

    private final class Probe {
        final Deposit d;
        final int cell;
        int left;
        Probe(Deposit d,int cell) {this.d=d;this.cell=cell;}

        boolean find(Part part) {
            left=6; // bound column and lithology calls even if every host fails
            return switch(d.type) {
                case KIMBERLITE_PIPE -> pipe();
                case GOLD_LODE,EPITHERMAL_GOLD,GREISEN_TIN -> vein(part);
                default -> lens();
            };
        }

        boolean hit(int x,int y,int z,Part part) {
            if(left<=0||y<Deposits.FLOOR||d.part(x,y,z)!=part||!owns(grid,cell,x,z)) return false;
            left--;
            return ground.accepts(d,x,y,z);
        }

        boolean vein(Part part) {
            // Probe along strike at several depths on each vein, across its waviness.
            int n=(int)d.p0;
            for(int j=0;j<6&&left>0;j++) for(int k=0;k<n;k++) {
                int y=(int)Math.floor(d.y-(.06+j*.09)*d.b);
                double v=d.veinOffset(k)+d.p2*(d.y-y);
                for(int i=-4;i<=4;i++) for(int t=-1;t<=1;t++) {
                    double u=i*.11*d.a;
                    int x=(int)Math.floor(d.x+u*d.cos-(v+t)*d.sin);
                    int z=(int)Math.floor(d.z+u*d.sin+(v+t)*d.cos);
                    if(hit(x,y,z,part)) return true;
                }
            }
            return false;
        }

        boolean pipe() {
            if(d.c<=0) return false;
            // Rare diamonds share one draw per 2x2x2 cluster. Skip whole groups
            // cheaply, then require an actual diamond under the barren cap.
            int y0=(int)Math.floor(d.y-d.p2-3);
            for(int j=0;j<48&&left>0;j++) {
                int y=y0-j*2;
                if(y<Deposits.FLOOR||d.y-y>d.b) break;
                int cx=(int)Math.floor(d.x+d.p0*(d.y-y)),cz=(int)Math.floor(d.z+d.p1*(d.y-y));
                for(int i=-2;i<=2;i++) for(int k=-2;k<=2;k++) {
                    int x=cx+2*i,z=cz+2*k;
                    if(!d.diamondCluster(x,y,z)) continue;
                    int x0=x-((x-(int)Math.floor(d.x))&1),z0=z-((z-(int)Math.floor(d.z))&1);
                    for(int bit=0;bit<8;bit++)
                        if(hit(x0+(bit&1),(y&~1)+((bit>>1)&1),z0+(bit>>2),Part.ORE)) return true;
                }
            }
            return false;
        }

        boolean lens() {
            int y=(int)Math.floor(d.y);
            for(int i=-2;i<=2&&left>0;i++) for(int k=-2;k<=2;k++) {
                int x=(int)Math.floor(d.x)+i,z=(int)Math.floor(d.z)+k;
                for(int dy=6;dy>=-6;dy--) if(hit(x,y+dy,z,Part.ORE)) return true;
            }
            return false;
        }
    }
}
