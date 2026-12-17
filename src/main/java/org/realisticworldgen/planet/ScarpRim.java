package org.realisticworldgen.planet;

/** Escarpment retreat: the outliers a scarp leaves behind it and the talus it sheds at its foot (R172).
 *
 *  A cliff line does not sit still. It retreats, and the two things it leaves are the evidence: BUTTES AND
 *  MESAS stranded ahead of the main scarp, remnants of caprock that the retreat has not yet consumed and
 *  which get smaller and rarer the further they stand from it; and a TALUS APRON banked against the foot of
 *  the face, the debris of everything the scarp has already lost. Nothing in the mod produced either, so a
 *  plateau edge read as a single clean step from the cap to the plain, which is the one thing a real
 *  escarpment never is.
 *
 *  WHAT IT READS. Two fields, both already persisted, so a restored planet rebuilds this identically without
 *  re-running the tectonics: the coarse height, and the fold scale that tells a tabular cap from ordinary
 *  ground. A multi-source walk outward from every cap gives each cell near one its distance beyond the rim
 *  and the height of the cap it stands below. Everything the sampler adds is built from those two
 *  interpolated fields and smooth noise, and it is RAISE-ONLY, so it can neither open a seam nor cut into
 *  anything placed before it. */
public final class ScarpRim {
    /** How far beyond a rim an outlier may stand, in cells. Further than this is a separate landform, not a
     *  remnant of this one. */
    private static final int OUTER=4;
    /** Wavelength of the field that decides where a remnant survives, in metres: butte-sized, not hill-sized. */
    private static final double OUTLIER_METRES=430;
    /** Metres of debris banked against the foot of a full-height scarp. */
    /** Metres of debris banked against the foot of a full-height scarp. Thinning it to 9 m was tried as a way
     *  to stop it burying the benches above it and made the bench count WORSE, so the apron is not what is
     *  costing them and it keeps the depth that looks right. */
    private static final double TALUS=16;
    /** A cap has to stand this far above the ground for a remnant of it to be worth the name. */
    private static final double RELIEF=14;
    private final long seed;
    private final PlanetGrid grid;
    private final float[] reach,cap;
    /** Cells whose interpolation neighbourhood can return a nonzero reach: the cheap test that keeps this
     *  stage off the bill for the 95% of land columns nowhere near a scarp. */
    private final boolean[] active;

    public ScarpRim(long seed,PlanetGrid grid,float[] height,float[] foldScale,int sea) {
        this.seed=seed;this.grid=grid;
        int count=grid.count;reach=new float[count];cap=new float[count];
        int[] queue=new int[count];int head=0,tail=0;
        byte[] distance=new byte[count];java.util.Arrays.fill(distance,(byte)(OUTER+1));
        for(int i=0;i<count;i++) {
            // The cap itself: tabular ground standing above the waterline. Its own cells get no remnants —
            // a butte ahead of the scarp is by definition not part of the cap.
            if(height[i]>sea&&StrataField.tabular(foldScale[i])>=.5) {distance[i]=0;cap[i]=height[i];queue[tail++]=i;}
        }
        while(head<tail) {
            int c=queue[head++];
            if(distance[c]>=OUTER) continue;
            for(int k=0;k<8;k++) {
                int j=grid.neighbor(c,DX[k],DZ[k]);
                if(j==c||distance[j]<=distance[c]+1) continue;
                distance[j]=(byte)(distance[c]+1);
                // The cap height travels outward with the walk, so a remnant is measured against the surface
                // it was cut from rather than against whatever happens to be nearby.
                cap[j]=Math.max(cap[j],cap[c]);
                queue[tail++]=j;
            }
        }
        for(int i=0;i<count;i++) {
            int d=distance[i];
            // 1 just outside the rim, falling to 0 at the outer limit, and 0 on the cap itself.
            reach[i]=d==0||d>OUTER ? 0 : (float)(1-(d-1)/(double)OUTER);
        }
        // PERFORMANCE. Every land column in the world would otherwise pay for an interpolation to discover
        // that it is nowhere near a scarp. A cell is marked active when ANY cell in the 3x3 around it carries
        // reach, which covers every neighbourhood a bilinear interpolation can read from that cell — so the
        // discrete test never skips a column whose continuous value is nonzero, and skipping cannot print a
        // step. Chunk generation has no headroom to spend on a field that is zero almost everywhere.
        active=new boolean[count];
        for(int i=0;i<count;i++) {
            if(reach[i]<=0) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) active[grid.neighbor(i,dx,dz)]=true;
        }
    }
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};
    /** How far into a scarp's apron this cell lies: 1 just beyond the rim, 0 at the outer limit and on the cap
     *  itself. Read by {@link StrataField}, because the face a scarp exposes is a cross-section of the cap's
     *  own beds and has to bed like it. */
    float reach(int cell) {return reach[cell];}
    float[] reachField() {return reach;}

    /** Raise-only relief at a column: the talus apron, plus a remnant of the cap where one survives. Returns
     *  0 away from every scarp, which is almost everywhere, for the cost of one interpolation. */
    public double relief(int face,double u,double v,double h,double sea) {
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        if(!active[grid.index(face,(int)Math.round(gx),(int)Math.round(gz))]) return 0;
        double near=grid.interpolate(reach,face,u,v);
        if(near<=.02) return 0;
        double top=grid.interpolate(cap,face,u,v),below=top-h;
        if(below<=RELIEF||h<=sea) return 0;
        // Every early return above has to be met by a term that is already zero when it fires, or the return
        // IS the cliff. The height and relief gates take care of themselves — both terms carry (below-RELIEF)
        // or a smoothstep in it — but the remnant does not vanish on its own at the outer limit or at the
        // waterline, and a remnant is tens of metres tall. Measured before these two gates: the worst step on
        // a fault scarp stayed at 0.999 of its coarse value however finely it was sampled, which is a cut.
        double edge=Noise.smooth(Noise.clamp((near-.02)/.18,0,1))*Noise.smooth(Noise.clamp((h-sea)/6,0,1));
        // TALUS. Debris banked against the face: thickest where the scarp is, thinning outward with the square
        // of the distance, and fading out where there is no face above it to shed from.
        double talus=TALUS*near*near*Noise.smooth(Noise.clamp((below-RELIEF)/45,0,1))*edge;
        // OUTLIERS. The bar the field has to clear rises with distance from the rim, so remnants are common
        // and broad against the scarp and rare and narrow far out — which is what retreat leaves behind. The
        // smooth band on the threshold is what gives a butte sloped flanks rather than a cylinder wall, and
        // the bedding transform then cuts those flanks into the same benches as the cap they came from.
        double patch=RegionalTerrain.field(seed+971,grid.config,face,u,v,OUTLIER_METRES);
        double survives=Noise.smooth(Noise.clamp((patch-(.82-1.15*near))/.30,0,1));
        double remnant=survives*(below-RELIEF)*(.30+.55*near)*edge;
        return talus+remnant;
    }
}
