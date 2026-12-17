package org.realisticworldgen.planet;

/** Which country is layered, and which weathers to a smooth slope.
 *
 *  The bedding-plane transform in {@link RegionalTerrain#bedding} is the strongest shape operator in the
 *  sampler, and it used to run on essentially all rock above the waterline: a render of any 1 km window
 *  showed the same fine horizontal corduroy on every slope in the frame. One operator applied everywhere is
 *  read as an artefact of the generator rather than as a property of the ground (R168), and it is not what
 *  rock does — benches and risers belong to BEDDED rock, sandstone and carbonate and stacked basalt, while a
 *  granite dome or a metamorphic belt weathers to a smooth slope with no layering to exploit.
 *
 *  So this field answers "is this stepped country?" from two independent things: the rock province, which
 *  says whether there are beds to weather out at all, and a large-scale terrane field, which decides which
 *  districts of otherwise suitable rock actually show it. The product is a minority of the land, measured
 *  rather than assumed (MountainGrainTests), and where it does apply the transform runs at full strength.
 *
 *  The province is a DISCRETE per-cell class, so it is turned into a per-cell number here and interpolated
 *  at sample time. Reading the class itself in the sampler steps the whole transform at every cell boundary
 *  — the trap that printed a 0.83 m seam when bedding read rock hardness off a rounded cell. */
public final class StrataField {
    /** Wavelength of the terrane field in metres: a district of stepped country, not a patch of it. */
    public static final double TERRANE_METRES=7600;
    /** Where the product of rock and terrane becomes stepped country, and over what band it comes in. */
    static final double BAR=.56,BAND=.26;
    /** Layering credited to tabular ground regardless of the column under it. */
    private static final double TABULAR=.82;
    /** Layering credited to a scarp face and the ground just beyond it. */
    private static final double SCARP=.88;
    private final long seed;
    private final PlanetGrid grid;
    private final float[] rock;
    private final ScarpRim scarp;
    /** The rock half of the key comes from {@link Lithology#flatLyingSediment}, sampled at cell centres and
     *  interpolated here. Sampling it rather than recomputing it is deliberate: the lithology package owns
     *  what "flat-lying sedimentary" means, and a second copy of that definition would drift from the one the
     *  materials are painted with, which is the same drift the shared bed geometry below avoids.
     *
     *  Interpolated because the lithology's own answer is per CELL — one stratigraphic column per region — and
     *  a discrete value read in the sampler steps the whole transform at every cell boundary, which in a
     *  height field is a cliff rather than a change of rock. The biome mask may threshold either form; the
     *  terrain has to use this one. */
    public StrataField(long seed,PlanetGrid grid,Lithology lithology,float[] foldScale,ScarpRim scarp) {
        this.seed=seed;this.grid=grid;this.scarp=scarp;rock=new float[grid.count];
        for(int i=0;i<grid.count;i++) {
            double[] block=grid.block(grid.face(i),grid.x(i),grid.z(i));
            // The tabular credit is taken over the 3x3 around the cell, not from the cell itself. A scarp face
            // is a CROSS-SECTION of the cap above it — the same beds, stood on end and exposed — so the cell
            // just outside a cap is the one place the bedding has to be strongest, and reading the cell alone
            // left the rim on whatever the plain below it was made of. Measured: escarpment transects carrying
            // two or more benches went from 26 of 95 to the figure in escarpmentsAreTerracedIntoBenches.
            double near=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) near=Math.max(near,tabular(foldScale[grid.neighbor(i,dx,dz)]));
            // The SCARP too, and this is the credit that matters most: a face below a cap exposes that cap's
            // beds in section, and the outliers ahead of it are pieces of the same cap. Measured without it,
            // the mean bedding strength along an escarpment transect was 0.306 — the risers were a third of a
            // bed and the bench detector could not see them — because the fold scale returns to ordinary
            // ground within a cell of the rim and the plain below is whatever lithology it happens to carry.
            rock[i]=(float)Math.max(Math.max(lithology.flatLyingSediment(block[0],block[1]),TABULAR*near),
                    SCARP*scarp.reach(i));
        }
    }
    /** How tabular the ground is: 0 on ordinary country and 1 on the interiors where TectonicLandforms cut the
     *  fold amplitude away - plateau caps, tableland tops and basin floors.
     *
     *  A tableland is flat-lying sedimentary rock BY CONSTRUCTION, whatever column the region carries, so it
     *  beds however hard the rock is and however much the belt around it was uplifted. This is also what puts
     *  benches on a plateau's escarpment: keyed to the rock alone, only 25 of 91 escarpment transects were
     *  terraced, because most plateau rims are not sandstone. */
    public static double tabular(double foldScale) {
        return Noise.clamp((TectonicLandforms.FOLD_FLOOR-foldScale)/TectonicLandforms.FOLD_FLOOR,0,1);
    }
    /** The interpolated rock key alone, for measurement. */
    public double layering(int face,double u,double v) {return grid.interpolate(rock,face,u,v);}
    /** 0 where rock weathers to a smooth slope, 1 in stepped country, with a smooth band between so a
     *  terrane fades in across a hillside instead of starting at a line. */
    public double terrane(int face,double u,double v) {
        double region=Noise.smooth(Noise.clamp(RegionalTerrain.field(seed+911,grid.config,face,u,v,TERRANE_METRES)*1.6+.5,0,1));
        double gated=Noise.smooth(Noise.clamp((layering(face,u,v)*(.30+.90*region)-BAR)/BAND,0,1));
        // A SCARP FACE is bedded whether or not its district is stepped country, and that exception is the
        // difference between a mesa and a ramp. The regional gate decides where bedding shows on ordinary
        // slopes — which is the minority R169 asks for — but a face cut through a flat-lying cap exposes those
        // beds by definition. Measured with the face inside the gate: mean strength along an escarpment
        // transect 0.334, risers a third of a bed, and 28 of 96 transects carrying two or more benches.
        double face2=Noise.smooth(Noise.clamp(grid.interpolate(scarp.reachField(),face,u,v)*1.5,0,1));
        return Math.max(gated,face2);
    }
}
