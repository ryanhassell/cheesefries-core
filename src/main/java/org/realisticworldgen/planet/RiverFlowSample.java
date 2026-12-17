package org.realisticworldgen.planet;

/**
 * Live flow of one river water voxel, as seen by every consumer (entities, particles, leaves, duckweed, fish, renderer).
 *
 * <p><b>Thread safety:</b> immutable record; safe to share and cache on any thread.</p>
 *
 * <p><b>Both-sides contract:</b> the server and the client produce this record from the same quantized field, so a value
 * built on either side from the same inputs is bit for bit equal. {@code speed} is
 * {@link RiverFlowLaw#liveSpeed(double,double)} of {@code baseSpeed} and {@code scale} at the calling side's game time.</p>
 *
 * <p>Signatures are frozen when RL-6 merges. {@code scaleKey} is an opaque key (today the reach cell index) naming what
 * shares one discharge scale; a channel key is a different, geometry-owning key and is not part of this record.</p>
 *
 * @param scaleKey   opaque key of the shared discharge scale (never a channel key)
 * @param dirX       downstream unit direction, x
 * @param dirZ       downstream unit direction, z
 * @param baseSpeed  the column's static base speed {@code u_col}, blocks per tick, at scale 1
 * @param scale      the interpolated per-reach scale at the calling side's game time
 * @param speed      live speed in blocks per tick, never above {@link RiverFlowLaw#ABS_CAP}
 * @param speedClass {@link RiverFlowLaw.SpeedClass#ordinal()} of the live speed
 * @param rapidClass {@link RiverFlowLaw#RAPID_NONE}, or the ordinal of {@code RiverNetwork.RapidClass}
 * @param rapid      rapid intensity in [0,1]
 * @param lateral    signed across-channel fraction n of the half-width (+n toward the channel normal); eta is its absolute value
 * @param minY       lowest water Y of the column
 * @param maxY       highest water Y of the column
 */
public record RiverFlowSample(long scaleKey,float dirX,float dirZ,float baseSpeed,float scale,float speed,
                              int speedClass,int rapidClass,float rapid,float lateral,int minY,int maxY) {
    public RiverFlowLaw.SpeedClass speedClassValue() {return RiverFlowLaw.SpeedClass.values()[speedClass];}
}
