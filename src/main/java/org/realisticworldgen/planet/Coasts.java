package org.realisticworldgen.planet;

/** What kind of coast each shore is, and the coastal relief that follows from it.
 *
 *  Exposure is the input the rest of the model lacked. It is measured as open-water FETCH: how far a wave can
 *  run toward a shore cell before it meets land, averaged over sixteen directions and capped at 20 km. It needs
 *  no wind field — swell arrives from storms far away in every direction — and it is what separates a headland
 *  from a cove standing on the same rock. Every threshold below is in metres or is a share, never a count of
 *  cells, because a 64 m cell and a 1 km cell must describe the same coast the same way.
 *
 *  The coast kind is then chosen from the four inputs the requirement names: exposure, the slope of the ground
 *  behind the shore (in metres of rise over a fixed distance, which is what made rocky coasts vanish on the big
 *  presets when it was a per-cell gradient), the sediment the transport model sorted there, and the runoff that
 *  arrives. Relief follows from the kind: a cliff steepens a hard, exposed shore that already rises inland, a
 *  wave-cut platform is planed at its foot, foredunes pile up behind an exposed sandy beach, and a sheltered
 *  muddy shore is flattened into a tidal flat. All four are raise-only and none touches the coarse field. */
public final class Coasts {
    public enum Kind {NONE,ROCKY,BEACH,BARRIER,MARSH,MOUTH,CLIFF}
    /** Planform and setting; one shore cell can carry several (a pocket beach in a cove). */
    public enum Form {HEADLAND,COVE,BAY,HARBOR,POCKET_BEACH,LONG_BEACH,DUNE_BACKED,WAVE_CUT_PLATFORM,TIDAL_FLAT,SALT_MARSH,MANGROVE,LAGOON}
    private static final Kind[] KINDS=Kind.values();
    private static final double FETCH_CAP=20000;
    /** Ocean cells this close to land get a measured fetch; beyond it the water is open by definition. */
    private static final int NEAR=3;
    /** The cliff face forms where the unmodified ground crosses the first 1.2 m above the water, so its
     *  steepness is set by that narrow band rather than by a taper exponent with an unbounded gradient. */
    private static final double CLIFF_BAND=1.2,CLIFF_MAX=24,PLATFORM_DEPTH=1,PLATFORM_REACH=5,PLATFORM_FADE=4;
    private static final double DUNE_AT=2.6,DUNE_SPAN=2.4,DUNE_HEIGHT=5,FLAT_DEPTH=.45;
    private final long seed;
    private final PlanetGrid grid;
    private final float[] exposure,cliff,platform,dune,flat;
    private final byte[] kind;
    private final short[] forms;
    public Coasts(long seed,PlanetGrid grid,float[] height,float[] exposure,float[] temperature,float[] moisture,Geology geology,
                  Drainage drainage,RiverNetwork rivers,Deltas deltas,SedimentTransport transport,ShoreForms shoreForms,OceanFloor floor) {
        this.seed=seed;this.grid=grid;this.exposure=exposure;int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        kind=new byte[count];forms=new short[count];
        var rawCliff=new float[count];var rawPlatform=new float[count];var rawDune=new float[count];var rawFlat=new float[count];
        int local=(int)Noise.clamp(Math.round(700/cellWidth),2,5),broad=(int)Noise.clamp(Math.round(5000/cellWidth),4,14);
        int behind=(int)Math.max(1,Math.round(600/cellWidth)),fronted=(int)Noise.clamp(Math.round(1400/cellWidth),1,4);
        // Sixteen directions at the inland radius, and not the square window of cells that used to be read.
        // The rise behind a shore is a MAXIMUM, and the maximum of a rough field over a window grows with the
        // number of samples in it however wide the window is in metres: the same 600 m of ground holds 361 of
        // SMALL's 64 m cells and 25 of LARGE's 341 m ones, and the measured mean rise came out 196.5 m against
        // 86.5 m. Most of that was the count. Sampling a fixed sixteen directions on both presets took SMALL
        // to 127.5 m, which is the honest figure — a small planet's coasts really are steeper, because its
        // cells resolve hills that LARGE averages away — and left LARGE at 82.4 m, barely moved. This is the
        // rule the class comment states for every other threshold here and this one was the exception to it.
        int[] rayX=new int[16],rayZ=new int[16];
        for(int k=0;k<16;k++) {rayX[k]=(int)Math.round(Math.cos(k*Math.PI/8)*behind);rayZ[k]=(int)Math.round(Math.sin(k*Math.PI/8)*behind);}
        var crests=shoreForms.barrierCrests();
        boolean[] mouth=new boolean[count];
        for(var delta:deltas.deltas()) mouth[delta.mouth()]=true;
        for(int i=0;i<count;i++) {
            int to=drainage.downstream(i);
            if(height[i]>sea&&rivers.contains(i)&&to>=0&&height[to]<=sea&&drainage.accumulation(i)>=20/grid.config.riverDensity()) mouth[i]=true;
        }
        for(int i=0;i<count;i++) {
            boolean land=height[i]>sea;
            if(!coastal(grid,height,i)) continue;
            double landLocal=landShare(grid,height,i,local),landBroad=landShare(grid,height,i,broad);
            var sediment=transport.sediment(i);
            if(land) {
                double rise=0;
                for(int k=0;k<16;k++) rise=Math.max(rise,height[grid.neighbor(i,rayX[k],rayZ[k])]-sea);
                double gradient=rise/(behind*cellWidth),hardness=geology.province(i).hardness,e=exposure[i];
                boolean barrier=false;
                for(int dz=-fronted;dz<=fronted&&!barrier;dz++) for(int dx=-fronted;dx<=fronted;dx++) {
                    int at=grid.neighbor(i,dx,dz);
                    if(shoreForms.cover(at)==ShoreForms.Cover.BAR||crests.get(at)) {barrier=true;break;}
                }
                // The beach lies at the waterline, which runs BETWEEN this cell's centre and the water beside it,
                // so its material is read from every cell around it that sits in the surf band rather than from
                // this centre alone — a land centre ten metres up is outside the band and carries hillslope grain.
                int sortedNear=0,fineNear=0,rockNear=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int at=grid.neighbor(i,dx,dz);double band=sea-height[at];
                    if(band<=-5||band>=6) continue;
                    var near=transport.sediment(at);
                    if(near==Sediment.SAND||near==Sediment.CARBONATE) sortedNear++;
                    else if(near==Sediment.ORGANIC||near==Sediment.SILT||near==Sediment.CLAY) fineNear++;
                    else rockNear++;
                }
                if(sortedNear+fineNear+rockNear>0) sediment=sortedNear>=fineNear&&sortedNear>=rockNear?Sediment.SAND
                        :fineNear>=rockNear?Sediment.ORGANIC:Sediment.GRAVEL;
                boolean fine=sediment==Sediment.ORGANIC||sediment==Sediment.SILT||sediment==Sediment.CLAY;
                boolean sorted=sediment==Sediment.SAND||sediment==Sediment.CARBONATE;
                // Calibrated against the measured shore (seed 847): exposure p50 .40 / p90 .54 and a 600 m rise
                // gradient p50 .087 / p90 .24 on LARGE. A cliff wants the exposed third of that and the steep
                // quarter together, which is what keeps it occasional; rock hardness only has to rule out
                // alluvium and unconsolidated sediment, since chalk cliffs are soft and still cliffs.
                Kind k;
                if(mouth[i]) k=Kind.MOUTH;
                else if(barrier) k=Kind.BARRIER;
                else if(e<.3&&gradient<.03&&fine) k=Kind.MARSH;
                else if(e>=.48&&rise>=18&&gradient>=.1&&hardness>=.5) k=Kind.CLIFF;
                // Rock where the surf zone could not sort the shore to sand, or where hard ground plunges too
                // steeply for a beach to hold.
                else if(!sorted&&!fine||hardness>=.62&&gradient>=.16) k=Kind.ROCKY;
                else k=Kind.BEACH;
                kind[i]=(byte)k.ordinal();
                if(landBroad<.40&&landLocal<.5) flag(i,Form.HEADLAND);
                if(k==Kind.CLIFF) rawCliff[i]=(float)(Noise.clamp(rise*.85,6,CLIFF_MAX)*Noise.smooth(Noise.clamp((e-.44)/.12,0,1)));
                if((k==Kind.BEACH||k==Kind.BARRIER)&&e>=.4&&gradient<.025&&temperature[i]>-.4
                        &&(sediment==Sediment.SAND||sediment==Sediment.CARBONATE)) {flag(i,Form.DUNE_BACKED);rawDune[i]=1;}
                if(k==Kind.MARSH) flag(i,temperature[i]>=.45?Form.MANGROVE:Form.SALT_MARSH);
            } else {
                double depth=sea-height[i],e=exposure[i];
                if(landBroad>=.55&&landBroad<=.85&&e<.45&&broad*cellWidth>=3000) flag(i,Form.BAY);
                if(landLocal>=.6&&e<.3&&local*cellWidth<=1200) flag(i,Form.COVE);
                if(e<.25&&depth>=5&&landLocal>=.5) flag(i,Form.HARBOR);
                if(shoreForms.cover(i)==ShoreForms.Cover.LAGOON) flag(i,Form.LAGOON);
                if(e<.3&&depth<5&&floor.passiveMargin(i)>.4&&(sediment==Sediment.SILT||sediment==Sediment.CLAY||sediment==Sediment.ORGANIC)
                        &&shoreForms.cover(i)==ShoreForms.Cover.NONE) {flag(i,Form.TIDAL_FLAT);rawFlat[i]=1;}
            }
        }
        // Every cell of a hot, wet delta lobe, not only its shore: the mangrove swamp is the whole delta plain.
        for(int i=0;i<count;i++) if(SedimentTransport.mangroveDelta(i,grid,deltas,temperature,moisture)) flag(i,Form.MANGROVE);
        // The platform is planed at the foot of a cliff or an exposed rock shore, so it is found from the land.
        for(int i=0;i<count;i++) {
            if(height[i]>sea||!coastal(grid,height,i)) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int at=grid.neighbor(i,dx,dz);Kind k=KINDS[kind[at]];
                if(height[at]>sea&&(k==Kind.CLIFF||k==Kind.ROCKY&&exposure[at]>=.45)) {flag(i,Form.WAVE_CUT_PLATFORM);rawPlatform[i]=1;}
            }
        }
        beachRuns(height,cellWidth);
        // A river keeps its own mouth: the channel is solved to meet the sea at its outlet grade, and a cliff
        // raised across it would leave the sampler to cut a slot through the cliff to reach that grade.
        for(int i=0;i<count;i++) if(rivers.contains(i)||mouth[i])
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) rawCliff[grid.neighbor(i,dx,dz)]=0;
        // Widened rather than averaged: a coast is a one-cell chain, and a 3x3 mean left a cliff at a third of
        // its height — a ninth where a single cell qualified — which measured most "cliffs" as gentle slopes.
        cliff=OceanFloor.widen(grid,rawCliff);platform=OceanFloor.widen(grid,rawPlatform);
        dune=OceanFloor.widen(grid,rawDune);flat=OceanFloor.widen(grid,rawFlat);
    }
    /** Open-water fetch around every near-shore cell, from 0 (landlocked) to 1 (open to the cap all round).
     *  Static and built before sediment transport, which reads it as wave energy. Land shore cells take the
     *  most exposed water beside them. */
    public static float[] exposure(PlanetGrid grid,float[] height) {
        int count=grid.count,sea=grid.config.seaLevel(),n=grid.n;double cellWidth=grid.config.cellWidth();
        int reach=(int)Noise.clamp(Math.round(FETCH_CAP/cellWidth),8,64);
        int[] offshore=OceanFloor.shoreDistance(grid,height,sea,NEAR+1);
        int[][] rayX=new int[16][reach+1],rayZ=new int[16][reach+1];
        for(int k=0;k<16;k++) for(int s=1;s<=reach;s++) {
            rayX[k][s]=(int)Math.round(Math.cos(k*Math.PI/8)*s);rayZ[k][s]=(int)Math.round(Math.sin(k*Math.PI/8)*s);
        }
        boolean bounded=grid.config.topology()==PlanetConfig.Topology.BOUNDED;
        float[] exposure=new float[count];
        for(int i=0;i<count;i++) {
            if(height[i]>sea) continue;
            if(offshore[i]>NEAR) {exposure[i]=1;continue;}
            int face=grid.face(i),x=grid.x(i),z=grid.z(i);double sum=0;
            for(int k=0;k<16;k++) {
                int fetch=reach;
                for(int s=1;s<=reach;s++) {
                    int gx=x+rayX[k][s],gz=z+rayZ[k][s];
                    // Past the edge of a bounded world is the ocean buffer, open all the way.
                    if(bounded&&(gx<0||gz<0||gx>=n||gz>=n)) break;
                    if(height[grid.index(face,gx,gz)]>sea) {fetch=s-1;break;}
                }
                sum+=(double)fetch/reach;
            }
            exposure[i]=(float)(sum/16);
        }
        for(int i=0;i<count;i++) {
            if(height[i]<=sea) continue;
            float most=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int at=grid.neighbor(i,dx,dz);
                if(height[at]<=sea) most=Math.max(most,exposure[at]);
            }
            exposure[i]=most;
        }
        return exposure;
    }
    static boolean coastal(PlanetGrid grid,float[] height,int cell) {
        int sea=grid.config.seaLevel();boolean land=height[cell]>sea;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(height[grid.neighbor(cell,dx,dz)]>sea!=land) return true;
        return false;
    }
    private static double landShare(PlanetGrid grid,float[] height,int cell,int radius) {
        int sea=grid.config.seaLevel(),land=0,total=0;
        for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
            if(dx*dx+dz*dz>radius*radius) continue;
            total++;if(height[grid.neighbor(cell,dx,dz)]>sea) land++;
        }
        return (double)land/total;
    }
    private void flag(int cell,Form form) {forms[cell]|=(short)(1<<form.ordinal());}
    /** Beaches measured as runs along the coast: a pocket beach is a short run held between rock, a long beach
     *  a run many kilometres long. Length is cells times cell width, which over a one-cell-wide chain of coastal
     *  cells is the shore length to within the diagonal factor. */
    private void beachRuns(float[] height,double cellWidth) {
        int count=grid.count;int[] queue=new int[count];boolean[] seen=new boolean[count];
        for(int i=0;i<count;i++) {
            if(seen[i]||kind[i]!=Kind.BEACH.ordinal()) continue;
            int head=0,tail=0;queue[tail++]=i;seen[i]=true;int rock=0;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(kind[to]==Kind.BEACH.ordinal()&&!seen[to]) {seen[to]=true;queue[tail++]=to;}
                    else if(kind[to]==Kind.ROCKY.ordinal()||kind[to]==Kind.CLIFF.ordinal()||has(to,Form.HEADLAND)) rock++;
                }
            }
            double length=tail*cellWidth;
            Form form=length<=1500&&rock>=2?Form.POCKET_BEACH:length>=5000?Form.LONG_BEACH:null;
            if(form!=null) for(int k=0;k<tail;k++) flag(queue[k],form);
        }
    }
    /** Coastal relief under this column: cliff, wave-cut platform, foredunes and tidal flat, each raise-only
     *  and each exactly h at the waterline. */
    public double surface(int face,double u,double v,double h,int sea) {
        if(h>sea) {
            // Raised TOWARD a cliff top: ground already above it is untouched, so a cliff steepens a coast that
            // rises inland instead of building a wall in front of low ground. At the waterline the target is
            // the sea itself, below h, so the column is unchanged there.
            double top=grid.interpolate(cliff,face,u,v);
            if(top>0) h=Math.max(h,sea+top*Noise.smooth(Noise.clamp((h-sea)/CLIFF_BAND,0,1)));
            double foredune=grid.interpolate(dune,face,u,v);
            if(foredune>0) {
                // A ridge that follows the contour just above the beach, broken by blowouts along its length.
                double ridge=1-Noise.smooth(Noise.clamp(Math.abs(h-sea-DUNE_AT)/DUNE_SPAN,0,1));
                double blowout=.55+.45*RegionalTerrain.field(seed+1201,grid.config,face,u,v,95);
                h+=foredune*DUNE_HEIGHT*ridge*blowout;
            }
            return h;
        }
        double depth=sea-h;
        double bench=grid.interpolate(platform,face,u,v);
        if(bench>0&&depth>PLATFORM_DEPTH)
            h=Math.max(h,Noise.lerp(h,sea-PLATFORM_DEPTH,bench*(1-Noise.smooth(Noise.clamp((depth-PLATFORM_REACH)/PLATFORM_FADE,0,1)))));
        double tidal=grid.interpolate(flat,face,u,v);
        if(tidal>0&&depth>FLAT_DEPTH)
            h=Math.max(h,Noise.lerp(h,sea-FLAT_DEPTH,tidal*(1-Noise.smooth(Noise.clamp((depth-3)/2,0,1)))));
        return h;
    }
    public Kind kind(int cell) {return KINDS[kind[cell]];}
    public boolean has(int cell,Form form) {return (forms[cell]&(1<<form.ordinal()))!=0;}
    public float exposure(int cell) {return exposure[cell];}
    /** Wave energy as a smoothly interpolable field. The per-cell value is right for choosing a coast CLASS,
     *  which may change abruptly; anything that shades a boundary a player walks across has to interpolate,
     *  or the boundary lands on a cell wall. */
    public float[] exposureField() {return exposure;}
    public int count(Kind k) {int n=0;for(byte b:kind) if(b==k.ordinal()) n++;return n;}
    public int count(Form form) {int n=0;for(int i=0;i<forms.length;i++) if(has(i,form)) n++;return n;}
}
