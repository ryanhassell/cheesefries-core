package org.realisticworldgen.planet;

/** VX-1 (design section 10). Columnar basalt: the joints of a thick, slowly cooled basalt flow, which split it into upright prisms a few
 *  blocks across (the Giant's Causeway, Fingal's Cave, the cliffs of the Columbia plateau). Pure geometry, no Minecraft classes: a function
 *  of (ground, position, depth) that says which {@link Piece} of the column pattern a block is, and {@code VolcanoColumn} turns the piece
 *  into a vanilla block.
 *
 *  <p>Where it shows ({@link Zone}):
 *  <ul><li>{@code CLIFF}: a steep face of a basaltic edifice within {@link #CLIFF_BAND} blocks of the sea. The surf cuts the colonnade open.</li>
 *  <li>{@code CAUSEWAY}: a flat lava bench just over the sea (1 to {@link #CAUSEWAY_TOP} blocks), in patches: the flat tops of the prisms,
 *  the pavement the surf has scoured.</li>
 *  <li>{@code CORE}: the exposed core of an OLD, THICK basaltic flow (older than {@link #CORE_AGE}; about {@link #THICK_SHARE} of flows are thick), in patches:
 *  the weathered carapace has gone and the colonnade shows.</li></ul>
 *
 *  <p>The pattern: the prisms are the cells of a jittered, warped Voronoi diagram about {@link #CELL} blocks across (hexagon-like, never a
 *  grid, and the same at every depth, so a prism is a vertical column and a cut face shows its joints as vertical lines). A block within
 *  {@link #JOINT_WIDTH} of a cell border is {@code JOINT}; the rest is {@code BODY} (basalt, axis y); and the top block of most prisms is a
 *  {@code CAP} (polished basalt: the flat, ground-smooth top of the column). */
public final class ColumnarBasalt {
    private ColumnarBasalt() {}

    public enum Zone {NONE,CLIFF,CAUSEWAY,CORE}
    /** What a block of a columnar column is: not columnar, the prism's rock, the joint between prisms, or the polished top of a prism. */
    public enum Piece {NONE,BODY,JOINT,CAP}

    /** Prism spacing in blocks (cells are 4 to 8 across), and how far a site may sit off its lattice point (a share of the spacing). */
    public static final double CELL=6.4,JITTER=.38;
    /** A block this close to the border between two prisms (blocks, measured as the difference of the two nearest site distances) is joint. */
    public static final double JOINT_WIDTH=1.0;
    /** The share of prisms whose top is polished. */
    public static final double CAP_SHARE=.75;
    /** A sea cliff is columnar from just under the water line up to this many blocks over the sea. */
    public static final int CLIFF_BAND=40,CLIFF_SINK=2;
    /** A causeway bench lies this many blocks over the sea at the most (and at least one: the sea washes the rest). */
    public static final int CAUSEWAY_TOP=7;
    /** A flow unit this old (a share of its life) has lost its carapace; about {@link #THICK_SHARE} of flow units are thick enough to have a core. */
    public static final double CORE_AGE=.45,THICK_SHARE=.45;
    /** Patches of causeway pavement and of exposed core are this many blocks across, and cover this share of an eligible unit. */
    public static final double CAUSEWAY_PATCH=29,CORE_PATCH=23,CAUSEWAY_SHARE=.6,CORE_SHARE=.6;

    /** Whether the ground's rock is basalt (a pahoehoe or aa flow), as opposed to the silicic lavas that do not joint into basalt prisms here. */
    static boolean basaltic(Volcanoes.Ground g) {
        return g.top()==Volcanoes.Cover.PAHOEHOE||g.top()==Volcanoes.Cover.AA;
    }
    /** Whether a flow unit is one of the thick ones (a hash of the unit: its thickness is not stored). */
    public static boolean thick(long unit) {
        return Noise.unit(Noise.mix(unit^0xC01ED0DEL))<THICK_SHARE;
    }
    private static boolean patch(long unit,long salt,double size,double share,int x,int z) {
        return .5+.5*Noise.value(Noise.mix(unit^salt),x/size,.35,z/size)<share;
    }

    /** The zone of the column at (x, z) whose top block stands at {@code topY}; NONE for ground that is not eligible. A steep sea face wins over a
     *  bench, and a bench over a core. */
    public static Zone zone(Volcanoes.Ground g,int topY,int x,int z) {
        if(g==null||g.chimney()>0||g.snow()!=null) return Zone.NONE;
        int rise=g.sea()==Volcanoes.NO_SEA?Integer.MIN_VALUE:topY-g.sea();
        var st=g.strata();
        if(st!=null&&st.steep()&&!st.floor()&&st.silica()<Volcanoes.SILICIC&&rise>=-CLIFF_SINK&&rise<=CLIFF_BAND) return Zone.CLIFF;
        if(!g.flowUnit()||!basaltic(g)||g.age()>=Volcanoes.SOIL_AGE) return Zone.NONE;
        if(rise>=1&&rise<=CAUSEWAY_TOP&&g.age()>=Volcanoes.FRESH_FLOW&&patch(g.unit(),0xCA05E4A7L,CAUSEWAY_PATCH,CAUSEWAY_SHARE,x,z)) return Zone.CAUSEWAY;
        if(g.age()>=CORE_AGE&&thick(g.unit())&&patch(g.unit(),0xC04E5L,CORE_PATCH,CORE_SHARE,x,z)) return Zone.CORE;
        return Zone.NONE;
    }

    /** The prism a block column belongs to: its site's hash (a unit number, for the polished top) and how far it stands from the nearest
     *  border (the difference of the two nearest site distances; 0 on the border itself). */
    public record Prism(long id,double margin) {}
    private static final long KX=0x9E3779B97F4A7C15L,KZ=0x632BE59BD9B4E019L;
    /** The prism at a block column of a world: the jittered, warped Voronoi cell. Pure in (seed, x, z). */
    public static Prism prism(long seed,int x,int z) {
        double px=x+.5+1.4*Noise.value(seed^0xC01A1L,x/8.0,.2,z/8.0),pz=z+.5+1.4*Noise.value(seed^0xC01A2L,x/8.0,.7,z/8.0);
        int ix=(int)Math.floor(px/CELL),iz=(int)Math.floor(pz/CELL);
        double d1=Double.MAX_VALUE,d2=Double.MAX_VALUE;long id=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int i=ix+dx,j=iz+dz;
            long h=Noise.mix(seed^0xC01B5L^i*KX^j*KZ);
            double sx=(i+.5+JITTER*2*(Noise.unit(h)-.5))*CELL,sz=(j+.5+JITTER*2*(Noise.unit(h^0x5EEDL)-.5))*CELL;
            double d=Math.hypot(px-sx,pz-sz);
            if(d<d1) {d2=d1;d1=d;id=h;} else if(d<d2) d2=d;
        }
        return new Prism(id,d2-d1);
    }

    /** The piece of the block {@code depth} blocks under the top of a column, or NONE where the column is not columnar. */
    public static Piece piece(Volcanoes.Ground g,long seed,int topY,int x,int z,int depth) {
        if(zone(g,topY,x,z)==Zone.NONE) return Piece.NONE;
        return piece(seed,x,z,depth);
    }
    /** The piece of the pattern at a depth, whatever the zone. */
    public static Piece piece(long seed,int x,int z,int depth) {
        var pr=prism(seed,x,z);
        if(pr.margin()<JOINT_WIDTH) return Piece.JOINT;
        if(depth==0&&Noise.unit(pr.id()^0xCA9L)<CAP_SHARE) return Piece.CAP;
        return Piece.BODY;
    }
}
