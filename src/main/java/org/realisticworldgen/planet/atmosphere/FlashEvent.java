package org.realisticworldgen.planet.atmosphere;

/**
 * One lightning flash (ATMOSPHERE-DESIGN 4.6, task T22): where and when, from which cell, and whether it reaches the
 * ground. Produced by {@link FlashGenerator} from the quantised records alone, so the server, every client and the map
 * compute the same list.
 *
 * <p>{@code y} is the flash's height in the cloud: for an intra-cloud flash a point inside the tower, for a
 * cloud-to-ground flash the cloud base it leaves from (the strike point is the ground under {@code (x, z)}).
 * {@code ahead} marks the cloud-to-ground strikes placed ahead of the core under the anvil.
 *
 * <p>Pure: imports only {@code java.*}.
 */
public record FlashEvent(long tick, double x, double y, double z, boolean cloudToGround, boolean ahead, long cellId) {
}
