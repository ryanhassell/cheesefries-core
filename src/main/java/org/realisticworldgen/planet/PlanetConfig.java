package org.realisticworldgen.planet;

/** Generation-critical values: serialized with a world, never read from live client settings. */
public record PlanetConfig(int side, int resolution, int plates, double oceanFraction,
                           double relief, double erosion, int seaLevel, Topology topology,
                           boolean latitude,double riverDensity,double lakeFrequency) {
    public PlanetConfig(int side,int resolution,int plates,double oceanFraction,double relief,double erosion,int seaLevel,Topology topology,boolean latitude) {
        this(side,resolution,plates,oceanFraction,relief,erosion,seaLevel,topology,latitude,1,.75);
    }
    public enum Topology { BOUNDED, WRAPPED, CUBE }
    public enum Size {
        SMALL(16_384, 256, 32), MEDIUM(65_536, 512, 48),
        LARGE(262_144, 768, 72), VERY_LARGE(1_048_576, 1024, 96);
        public final int side, resolution, plates;
        Size(int side, int resolution, int plates) {
            this.side = side; this.resolution = resolution; this.plates = plates;
        }
        public PlanetConfig config() {
            return new PlanetConfig(side, resolution, plates, .70, 1, .45, 63, Topology.BOUNDED, true);
        }
    }
    public PlanetConfig {
        require(side >= 4096 && side <= 1_048_576 && side % 16 == 0, "side must be a multiple of 16 in [4096,1048576]");
        require(resolution >= 32 && resolution <= 1024, "resolution must be in [32,1024]");
        require(topology != Topology.CUBE || resolution <= 512, "cube resolution must be at most 512 per face (1,572,864 total cells)");
        // R226: a seamless cube turns ground about tile corners at multiples of side/2, which stay on chunk borders
        // only when side/2 is a multiple of 16 (CubeSeams).
        require(topology != Topology.CUBE || side % 32 == 0, "cube side must be a multiple of 32 so every face edge is a chunk border");
        require(plates >= 8 && plates <= 96, "plates must be in [8,96]");
        require(Double.isFinite(oceanFraction) && oceanFraction >= .5 && oceanFraction <= .9, "oceanFraction must be in [0.5,0.9]");
        require(Double.isFinite(relief) && relief >= .25 && relief <= 1.4, "relief must be in [0.25,1.4]");
        require(Double.isFinite(erosion) && erosion >= 0 && erosion <= 1, "erosion must be in [0,1]");
        require(seaLevel >= 32 && seaLevel <= 96, "seaLevel must be in [32,96]");
        require(topology != null, "topology is required");
        require(Double.isFinite(riverDensity)&&riverDensity>=.25&&riverDensity<=4,"riverDensity must be in [0.25,4]");
        require(Double.isFinite(lakeFrequency)&&lakeFrequency>=0&&lakeFrequency<=3,"lakeFrequency must be in [0,3]");
    }
    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalArgumentException(error);
    }
    public int faces() { return topology == Topology.CUBE ? 6 : 1; }
    public int cells() { return faces() * resolution * resolution; }
    public double cellWidth() { return (double) side / resolution; }
}
