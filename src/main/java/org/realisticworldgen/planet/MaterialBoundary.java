package org.realisticworldgen.planet;

/** Where one surface material gives way to the next.
 *
 *  A rock province and a sediment class are DISCRETE. There is no value halfway between basalt and sand, so
 *  unlike height or moisture they cannot be interpolated: the contact between two of them is a curve, and the
 *  only question is what shape that curve has. Read at the rounded coarse cell — {@code grid.cellAt} — the
 *  answer was the cell edge itself, an axis-aligned straight line 64 m long on SMALL and 341 m long on LARGE,
 *  meeting its neighbours at right angles in a four-way junction. That is what a player reported as "square
 *  shaped differences in coastline material, basalt and sand", and it is what R168 forbids by name.
 *
 *  Nothing here changes what a cell is made of. The physics keeps assigning a province and a sediment class
 *  per coarse cell; only the QUESTION "which cell's material is under this block" is answered differently, so
 *  area shares are preserved to within sampling noise and a block still reads exactly one cell's material.
 *
 *  Two mechanisms, and both are needed. The first attempt used only the second and it measurably worked and
 *  visibly failed — 0% of contacts left on a cell edge, and a rendered map that still showed rectangles,
 *  because a smooth warp whose wavelengths are all longer than a cell is locally a TRANSLATION: it slides the
 *  grid sideways without bending it. That is the whole lesson of rule 10 in one picture.
 *
 *  1. A jittered lattice. Each cell's site is displaced by up to {@link #JITTER} of a cell from the lattice
 *     point, deterministically from its canonical index, and a block belongs to the nearest site. The
 *     partition is then an irregular polygon mesh — three-way junctions, unequal edge lengths, no right
 *     angles — instead of a chequerboard. Jitter is held at or below half a cell so the nearest site is
 *     always inside the 3x3 block searched, and so every cell keeps a region containing its own lattice point.
 *
 *  2. A domain warp on the query point, as fractal noise: four octaves an octave apart, each amplitude 45% of
 *     the one above. This is what bends the polygon edges into curves, and the octave series is what makes
 *     the curve look the same however close you stand to it. A fifth octave is sized in METRES rather than
 *     cells, because the eye-level raggedness of a contact should not grow with the preset.
 *
 *  Amplitudes are held so that each octave's displacement gradient stays under one. The sum can still exceed
 *  one where octaves align, which folds the map and leaves a detached patch of the far material near the
 *  contact. A little of that is an outcrop and reads well. A lot of it is speckle, which is the other way to
 *  fail R168, and is why the gain is 0.45 rather than the usual 0.5.
 */
public final class MaterialBoundary {
    /** Site displacement, in cells. At most half, or a 3x3 search can miss the nearest site. */
    private static final double JITTER=.46;
    /** Domain warp: longest wavelength in cells, its amplitude in cells, and how the series decays. */
    private static final double WAVELENGTH=2.2,AMPLITUDE=.40,LACUNARITY=2,GAIN=.5;
    private static final int OCTAVES=4;
    /** The eye-level ragged edge, in BLOCKS. Sized in metres so it is the same on every preset. */
    private static final double FINE_WAVELENGTH=31,FINE_AMPLITUDE=2.6;
    private MaterialBoundary() {}

    /** The coarse cell whose material class applies at a block column. */
    public static int cell(PlanetGrid grid,long seed,double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return cell(grid,seed,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5);
    }

    /** The same lookup from face grid coordinates, for callers already inside the sampler. */
    public static int cell(PlanetGrid grid,long seed,int face,double gx,double gz) {
        double u=2*(gx+.5)/grid.n-1,v=2*(gz+.5)/grid.n-1;
        double wx=gx+warp(grid,seed,0x5D3A1F,face,u,v),wz=gz+warp(grid,seed,0x1AC70B,face,u,v);
        int baseX=(int)Math.round(wx),baseZ=(int)Math.round(wz);
        int nearest=-1;double best=Double.MAX_VALUE;
        for(int oz=-1;oz<=1;oz++) for(int ox=-1;ox<=1;ox++) {
            int lx=baseX+ox,lz=baseZ+oz;
            // The jitter is keyed on the CANONICAL index, so a cell reached from two faces of a cube or from
            // both sides of a wrapped edge gets one site rather than two, and the partition has no seam. The
            // lattice position stays the local one, which is the same physical point: unfolding a cube edge
            // maps cell centres exactly onto cell centres (PlanetGrid.index).
            int index=grid.index(face,lx,lz);
            long hash=Noise.mix(index*0x9E3779B97F4A7C15L^seed*0x632BE59BD9B4E019L);
            double sx=lx+JITTER*signed(hash),sz=lz+JITTER*signed(Noise.mix(hash));
            double distance=(wx-sx)*(wx-sx)+(wz-sz)*(wz-sz);
            if(distance<best) {best=distance;nearest=index;}
        }
        return nearest;
    }

    private static double signed(long hash) { return (hash>>>11)*0x1.0p-52-1; }

    private static double warp(PlanetGrid grid,long seed,long salt,int face,double u,double v) {
        double cells=grid.n*.5,sum=0,amplitude=AMPLITUDE,wavelength=WAVELENGTH;
        for(int octave=0;octave<OCTAVES;octave++) {
            // PlanetModel.fieldNoise is the ONE noise construction here that is seamless across cube faces and
            // across a wrapped world's edges. A local copy would put a straight contact back along every face
            // seam, which is the artefact this class exists to remove.
            sum+=amplitude*PlanetModel.fieldNoise(grid.config,seed^salt^(octave*0x9E37L),face,u,v,cells/wavelength);
            amplitude*=GAIN;wavelength/=LACUNARITY;
        }
        return sum+FINE_AMPLITUDE/grid.config.cellWidth()
                *PlanetModel.fieldNoise(grid.config,seed^salt^0x6E91A3L,face,u,v,cells*grid.config.cellWidth()/FINE_WAVELENGTH);
    }
}
