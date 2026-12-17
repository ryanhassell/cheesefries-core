package org.realisticworldgen.planet;

import java.util.*;

public final class ChandelierGardens {
 private ChandelierGardens() {}

 public static final double DRY = .35, DRY_RELAXED = .5, DRAINED = 12, ROOF_TOL = 4, SPACING = 4000;
 public static final int HALL_HEIGHT_MIN = 16, FALL_MIN = 6;
 public static final int MIN_CHANDELIERS = 8, MAX_CHANDELIERS = 24, ROOT_SPACING = 4, CUPOLA_MAX = 5;
 /** Volume cell cap of a garden body (an ordinary body is capped at 300000). */
 public static final int MAX_CELLS = 1_600_000;
 private static final long SALT = 0xC4A9DE11E7L;
 private static final int SHELL = HypogeneCaves.SHELL;
 private static final double WALL_NOISE = .07, SHELL_MARGIN = .3;

 /** The four siting facts of one source at one stage. */
 public record Facts(boolean carbonateHost, double lift, double moisture, int rank, int count) {}

 /** The clause test. {@code relaxed} is the best-site fallback: moisture up to {@link #DRY_RELAXED}, any heat rank. */
 public static boolean admit(Facts f, boolean relaxed) {
  if (!f.carbonateHost()) return false;
  if (f.lift() < DRAINED) return false;
  if (f.moisture() > (relaxed ? DRY_RELAXED : DRY)) return false;
  return relaxed || f.rank() < (int)Math.ceil(f.count() / 3.0);
 }

 /** A source that may become a garden: the stage that drained it and how strongly it is fed. */
 public record Plan(DeepCaveSources.Source source, int stage, double level, double moisture, double score,
  boolean strict) {}

 /** What furnishing a built garden produced. {@code roots} rows: x, y(top), z, trunk length, branch count, cells. */
 public record Furnished(List<int[]> roots, int rimstone, int pearls, int poolCells, int poolDropped) {}

 /** Candidate plans, best-fed first: the strict ones then the relaxed-only ones. */
 static List<Plan> candidates(PlanetModel model, List<DeepCaveSources.Source> sources) {
  return candidates(model, sources, new int[6]);
 }

 /** As above; {@code why} counts sources that got as far as: [0] seen, [1] a drained stage, [2] thick enough ground,
  *  [3] carbonate at the roof, [4] a strict plan, [5] a relaxed-only plan (sources too wet or too weak for either
  *  are not looked at: they cost a lithology profile each). */
 public static List<Plan> candidates(PlanetModel model, List<DeepCaveSources.Source> sources, int[] why) {
  var out = new ArrayList<>(plans(model, sources, false, why));
  out.addAll(plans(model, sources, true, why));
  return out;
 }

 /** The strict plans ({@code relaxed} false: moisture at most .35 and top-third heat) or, with {@code relaxed}, the
  *  plans that only the best-site fallback accepts (moisture at most .5, any rank). Best-fed first. */
 static List<Plan> plans(PlanetModel model, List<DeepCaveSources.Source> sources, boolean relaxed, int[] why) {
  var scores = new ArrayList<Double>();
  for (var s : sources) scores.add(s.heat() * s.district());
  var sorted = new ArrayList<>(scores);
  sorted.sort(Comparator.reverseOrder());
  var paleo = PaleoBaseLevels.of(model);
  int sea = model.config.seaLevel();
  var out = new ArrayList<Plan>();
  for (int i = 0; i < sources.size(); i++) {
   var s = sources.get(i);
   double score = scores.get(i);
   int rank = sorted.indexOf(score);
   double moisture = model.moisture(s.cell());
   // cheap clauses first: a wet or weak source never reaches the (expensive) lithology profile
   boolean strictEligible = admit(new Facts(true, DRAINED, moisture, rank, sources.size()), false);
   if (relaxed ? strictEligible || !admit(new Facts(true, DRAINED, moisture, rank, sources.size()), true) : !strictEligible)
    continue;
   Plan best = null;
   Lithology.Profile profile = null;
   int ground = Integer.MIN_VALUE;
   boolean lifted = false, thick = false, rock = false;
   why[0]++;
   double[] c = hallCentre(s);
   for (int k = 1; k < paleo.stageCount(); k++) {
    double level = paleo.levelAt(c[0], c[1], k);
    double lift = level - s.head();
    if (lift < DRAINED) continue;
    lifted = true;
    if (profile == null) { // once per source: the hall centre does not move with the stage
     ground = model.column((int)Math.floor(c[0]), (int)Math.floor(c[1])).top(sea);
     profile = model.lithology.profile(c[0] + .5, c[1] + .5);
    }
    if (level + HypogeneCaves.ROOF + 2 > ground) continue; // cupolas that would thin the roof are clipped by the fill
    thick = true;
    if (!carbonate(profile.at(level + .5)) || !carbonate(profile.at(level - 6.5))
     || !carbonate(profile.at(level + 2.5))) continue;
    rock = true;
    if (!admit(new Facts(true, lift, moisture, rank, sources.size()), relaxed)) continue;
    if (best == null || level < best.level()) best = new Plan(s, k, level, moisture, score, !relaxed);
   }
   if (lifted) why[1]++;
   if (thick) why[2]++;
   if (rock) why[3]++;
   if (best != null) { out.add(best); why[relaxed ? 5 : 4]++; }
  }
  out.sort(Comparator.comparingDouble((Plan p) -> -p.score()).thenComparingLong(p -> p.source().id()));
  return out;
 }

 static boolean carbonate(Lithology.Unit u) { return u == Lithology.Unit.LIMESTONE || u == Lithology.Unit.KARST; }

 private static double r(long key, int a) { return Noise.unit(key ^ (a * 0x9E3779B97F4A7C15L)); }

 /** The unit vector toward the pool end and the rough hall centre of a source. */
 private static double[] hallCentre(DeepCaveSources.Source s) {
  long k = s.id() ^ SALT;
  double len = Math.hypot(s.axisX(), s.axisZ());
  double ax = len == 0 ? 1 : s.axisX() / len, az = len == 0 ? 0 : s.axisZ() / len;
  double dir = r(k, 3) < .5 ? -1 : 1;
  double a = 20 + 15 * r(k, 1);
  double ex = s.x() + dir * ax * (5 + 6 * r(k, 4)), ez = s.z() + dir * az * (5 + 6 * r(k, 4));
  return new double[]{ex + dir * ax * .3 * a, ez + dir * az * .3 * a, dir * ax, dir * az, ex, ez};
 }

 /** The ballroom: a union of two or three wandering lobes, alcoves, a flat roof with cupolas, a falling floor. */
 public static final class Hall {
  public final long seed;
  public final double cx, cz, eux, euz, evx, evz, entryX, entryZ, halfLength, halfWidth;
  final double[][] lobes, alcoves, cupolas; // lobes: u v a b; alcoves: u v a b; cupolas: u v r depth
  public final int roofY, floorHigh, floorLow, waterTop, poolDepth;
  public final boolean pool;
  final double uMin, uMax;
  int minX, minZ, maxX, maxZ, sizeX;
  short[] floor, ceil;
  byte[] kind; // 0 outside, 1 shell ring, 2 hall, 3 alcove
  float[] core;

  Hall(DeepCaveSources.Source s, Plan plan) {
   seed = s.id() ^ SALT;
   double[] c = hallCentre(s);
   cx = c[0]; cz = c[1]; eux = c[2]; euz = c[3]; evx = -euz; evz = eux;
   entryX = c[4]; entryZ = c[5];
   halfLength = 20 + 15 * r(seed, 1);
   halfWidth = 11 + 7 * r(seed, 2);
   double A = halfLength, B = halfWidth;
   int n = r(seed, 5) < .45 ? 2 : 3;
   lobes = new double[n][];
   for (int i = 0; i < n; i++) {
    double t = n == 1 ? 0 : i / (double)(n - 1);
    double u = -.45 * A + t * .9 * A + (r(seed, 10 + i) - .5) * .12 * A;
    double v = (i % 2 == 0 ? -1 : 1) * B * (.1 + .25 * r(seed, 20 + i));
    double a = A * (n == 2 ? .62 : .5) * (.9 + .2 * r(seed, 30 + i));
    double b = B * (.7 + .3 * r(seed, 40 + i)) * (i == n - 1 ? 1.15 : 1);
    lobes[i] = new double[]{u, v, a, b};
   }
   int na = 2 + (int)(3 * r(seed, 6));
   alcoves = new double[na][];
   for (int i = 0; i < na; i++) {
    var l = lobes[(int)(r(seed, 50 + i) * n) % n];
    double side = r(seed, 60 + i) < .5 ? -1 : 1;
    alcoves[i] = new double[]{l[0] + (r(seed, 70 + i) - .5) * l[2], l[1] + side * l[3] * (.85 + .15 * r(seed, 80 + i)),
     3 + 3 * r(seed, 90 + i), 3 + 3 * r(seed, 100 + i)};
   }
   int nc = 3 + (int)(4 * r(seed, 7));
   cupolas = new double[nc][];
   for (int i = 0; i < nc; i++) {
    cupolas[i] = new double[]{(-.7 + 1.3 * r(seed, 110 + i)) * A, (r(seed, 120 + i) - .5) * B,
     2.5 + 2.5 * r(seed, 130 + i), 2 + 3 * r(seed, 140 + i)};
   }
   int jitter = (int)Math.round(2 * (r(seed, 8) - .5) * 2);
   roofY = (int)Math.round(plan.level()) + jitter;
   waterTop = (int)Math.floor(s.head() - .8); // cells y <= waterTop are water (HypogeneCaves: y+.5 <= head-.3)
   int d = 1 + (int)(4 * r(seed, 9));
   int drop = 6 + (int)(5 * r(seed, 11));
   int h0 = 16 + (int)(11 * r(seed, 12));
   // Card section 3.3: the hall is 16 to 26 high at its high end, the floor falls 6 to 10 toward the pool end, and the pool
   // is 1 to 4 deep. A pool no deeper than half the fall keeps the water at the low end; where the drained height is
   // short the room is found by first shortening the hall (never under 16), then the fall (never under 6), then deepening
   // the pool (never over 4). A site that still does not fit is not viable (no garden), it is never squeezed under the card.
   d = Math.max(1, Math.min(d, drop / 2));
   int room = roofY - waterTop - 1; // blocks from the first dry layer up to the roof
   while (h0 + drop - d > room && h0 > 16) h0--;
   while (h0 + drop - d > room && drop > 6) drop--;
   while (h0 + drop - d > room && d < 4) d++;
   // The hall's floor falls `drop` blocks toward the pool end from a high end H0 under the flat roof. Where that would
   // put the low end deeper than d below the present table the pool bottom is flattened at depth d (1 to 4 deep);
   // where it would stay above the table the hall is dry.
   int fHigh = roofY - h0, fLow = fHigh - drop;
   if (fLow < waterTop + 1 - d) { fLow = waterTop + 1 - d; fHigh = Math.max(fHigh, fLow + drop); }
   boolean poolable = fLow <= waterTop;
   if (!poolable && fLow < waterTop + 1) { fLow = waterTop + 1; fHigh = Math.max(fHigh, fLow + drop); }
   floorHigh = fHigh; floorLow = fLow; pool = poolable; poolDepth = poolable ? waterTop + 1 - fLow : 0;
   double lo = 1e9;
   for (var l : lobes) lo = Math.min(lo, l[0] - l[2]);
   uMin = lo;
   var last = lobes[n - 1];
   uMax = last[0] + .6 * last[2];
  }

  public boolean viable() { return roofY - floorHigh >= HALL_HEIGHT_MIN && floorHigh - floorLow >= FALL_MIN; }

  /** The box the hall can reach, with the wander and the shell. */
  int[] reach() {
   double R = Math.max(halfLength, halfWidth) * 1.35 + SHELL + 3;
   return new int[]{(int)Math.floor(cx - R), (int)Math.floor(cz - R), (int)Math.ceil(cx + R), (int)Math.ceil(cz + R)};
  }

  private double wander(double x, double z) {
   return .13 * Noise.value(seed ^ 0x51L, x * .08, 0, z * .08) + .06 * Noise.value(seed ^ 0x52L, x * .21, 0, z * .21);
  }

  private double lobeMetric(double[] l, double u, double v, double w) {
   return Math.sqrt(sq((u - l[0]) / l[2]) + sq((v - l[1]) / l[3])) * (1 - w);
  }

  static double sq(double x) { return x * x; }

  /** Fills the per-column tables over the body box. */
  void bake(int x0, int z0, int x1, int z1) {
   minX = x0; minZ = z0; maxX = x1; maxZ = z1;
   sizeX = x1 - x0 + 1;
   int sizeZ = z1 - z0 + 1;
   floor = new short[sizeX * sizeZ];
   ceil = new short[sizeX * sizeZ];
   kind = new byte[sizeX * sizeZ];
   core = new float[sizeX * sizeZ];
   double range = uMax - uMin;
   for (int z = z0; z <= z1; z++) {
    for (int x = x0; x <= x1; x++) {
     int col = (z - z0) * sizeX + (x - x0);
     double px = x + .5, pz = z + .5;
     double dx = px - cx, dz = pz - cz;
     double u = dx * eux + dz * euz, v = dx * evx + dz * evz;
     double w = wander(px, pz);
     double mainM = 9;
     for (var l : lobes) mainM = Math.min(mainM, lobeMetric(l, u, v, w));
     double alcM = 9;
     for (var a : alcoves) alcM = Math.min(alcM, lobeMetric(a, u, v, w * .5));
     byte k = 0;
     double m = Math.min(mainM, alcM);
     if (mainM <= 1 + WALL_NOISE) k = 2;
     else if (alcM <= 1 + WALL_NOISE) k = 3;
     else if (m <= 1 + WALL_NOISE + SHELL_MARGIN) k = 1;
     kind[col] = k;
     core[col] = (float)m;
     // the fall is warped by a few blocks, so the floor contours wander instead of running in parallel lines
     double t = Noise.clamp((u + 5 * Noise.value(seed ^ 0x57L, px * .06, 0, pz * .06) - uMin) / range, 0, 1);
     double s = Noise.smooth(Noise.clamp((t - .3) / .7, 0, 1)); // the floor stays high, then falls to the pool end
     double bump = 1.3 * (.5 + .5 * Noise.value(seed ^ 0x53L, px * .17, 0, pz * .17));
     double bumpFactor = 1 - Noise.smooth(Noise.clamp((s - .85) / .15, 0, 1));
     floor[col] = (short)Math.floor(floorHigh - (floorHigh - floorLow) * s + bump * bumpFactor + .5);
     double cup = 0;
     for (var c : cupolas) {
      double cd = Math.hypot(u - c[0], v - c[1]) * (1 + .35 * Noise.value(seed ^ 0x54L, px * .3, 0, pz * .3));
      if (cd < c[2]) cup = Math.max(cup, c[3] * (1 - sq(cd / c[2])));
     }
     int roof = roofY + (int)Math.round(cup);
     if (k == 3) roof = roofY - 4 - (int)Math.round(2 * (.5 + .5 * Noise.value(seed ^ 0x55L, px * .2, 0, pz * .2)));
     ceil[col] = (short)roof;
    }
   }
  }

  int col(int x, int z) { return (z - minZ) * sizeX + (x - minX); }
  boolean inBox(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
  public int kindAt(int x, int z) { return inBox(x, z) ? kind[col(x, z)] : 0; }
  public int floorAt(int x, int z) { return floor[col(x, z)]; }
  public int ceilAt(int x, int z) { return ceil[col(x, z)]; }

  /** 0 core, 1 hall interior, 2 shell, 3 outside. */
  int zone(int x, int y, int z) {
   if (!inBox(x, z)) return 3;
   int c = col(x, z);
   int k = kind[c];
   if (k == 0) return 3;
   int fl = floor[c], ce = ceil[c];
   // The wall is not a vertical prism: the roof edge is corbelled in, the floor edge is banked, and a 3D wobble makes bays.
   if (y < fl - SHELL || y > ce + SHELL) return 3;
   double up = Noise.clamp((y - (ce - 6)) / 6.0, 0, 1), low = Noise.clamp((fl + 4 - y) / 4.0, 0, 1);
   double lim = 1 - .2 * up * up - .1 * low * low
    + WALL_NOISE * Noise.value(seed ^ 0x56L, (x + .5) * .09, y * .14, (z + .5) * .09);
   double m = core[c];
   if (k >= 2 && y >= fl && y <= ce && m <= lim) return m <= .7 * lim && y >= fl + 1 && y <= ce - 1 ? 0 : 1;
   return y >= fl - SHELL && y <= ce + SHELL && m <= lim + SHELL_MARGIN ? 2 : 3;
  }
 }

 /** Builds the garden body of a plan, or null when the plan's geometry does not fit. */
 static HypogeneCaves.Body body(PlanetModel model, Plan plan) {
  var s = plan.source();
  var hall = new Hall(s, plan);
  if (!hall.viable()) return null;
  if (!hallInCarbonate(model, hall)) return null;
  int[] reach = hall.reach();
  int minX = Math.min(reach[0], (int)Math.floor(s.x() - 5)), minZ = Math.min(reach[1], (int)Math.floor(s.z() - 5));
  int maxX = Math.max(reach[2], (int)Math.ceil(s.x() + 5)), maxZ = Math.max(reach[3], (int)Math.ceil(s.z() + 5));
  int minY = (int)Math.floor(s.y() - 5), maxY = hall.roofY + CUPOLA_MAX + SHELL + 1;
  long cells = (long)(maxX - minX + 1) * (maxZ - minZ + 1) * (maxY - minY + 1);
  if (cells > MAX_CELLS || maxY <= minY) return null;
  hall.bake(minX, minZ, maxX, maxZ);
  int ex = (int)Math.floor(hall.entryX), ez = (int)Math.floor(hall.entryZ);
  double bodyY = hall.floorAt(ex, ez) + 1;
  return new HypogeneCaves.Body(s.id(), s, hall.entryX, bodyY, hall.entryZ, hall.eux, hall.euz,
   hall.halfLength, hall.halfWidth, hall.roofY - hall.floorHigh, s.y(), minX, minY, minZ, maxX, maxY, maxZ, hall);
 }

 /** The hall must stand in limestone or karst from the floor to the roof at its centre, its entry and its pool lobe. */
 private static boolean hallInCarbonate(PlanetModel model, Hall h) {
  var last = h.lobes[h.lobes.length - 1];
  double[][] at = {{h.cx, h.cz}, {h.entryX, h.entryZ},
   {h.cx + h.eux * last[0] + h.evx * last[1], h.cz + h.euz * last[0] + h.evz * last[1]}};
  for (var p : at) {
   var profile = model.lithology.profile(p[0] + .5, p[1] + .5);
   int rock = 0, all = 0;
   for (int y = h.floorLow; y <= h.roofY; y++) {
    all++;
    if (carbonate(profile.at(y + .5))) rock++;
   }
   if (rock < all * .9) return false;
  }
  return true;
 }

 // ------------------------------------------------------------------------------------------------ furnishing

 private static boolean solid(HypogeneCaves.Code c) {
  return c != HypogeneCaves.Code.AIR && c != HypogeneCaves.Code.WATER && c != HypogeneCaves.Code.KEEP;
 }

 private static boolean free(HypogeneCaves.Volume v, int x, int y, int z) {
  return v.at(x, y, z) == HypogeneCaves.Code.AIR;
 }

 /** Pool, rimstone, pearls and chandeliers in a freshly filled garden volume. Returns null when too few chandeliers fit. */
 static Furnished furnish(HypogeneCaves.Volume v) {
  Hall h = v.body.hall();
  int[] counts = new int[2];
  var pool = keepLowestBasin(v, h, counts);
  int rim = rimstone(v, h, pool);
  int pearls = pearls(v, h, pool);
  var roots = chandeliers(v, h);
  if (roots.size() < MIN_CHANDELIERS) return null;
  roofCrust(v, h, roots);
  return new Furnished(List.copyOf(roots), rim, pearls, counts[0], counts[1]);
 }

 /** Only the lowest basin holds water: every other water component in the hall is dried. Returns the kept cells; counts = {kept, dropped}. */
 private static Set<Long> keepLowestBasin(HypogeneCaves.Volume v, Hall h, int[] counts) {
  var water = new HashSet<Long>();
  for (int z = h.minZ; z <= h.maxZ; z++) {
   for (int x = h.minX; x <= h.maxX; x++) {
    if (h.kindAt(x, z) < 2) continue;
    int fl = h.floorAt(x, z);
    for (int y = Math.max(v.body.minY(), fl); y <= Math.min(v.body.maxY(), h.waterTop); y++) {
     if (v.at(x, y, z) != HypogeneCaves.Code.WATER) continue;
     long k = pack(x, y, z);
     water.add(k);
    }
   }
  }
  if (water.isEmpty()) return Set.of();
  var keep = lowestBasin(water);
  int dropped = 0;
  for (long k : water) {
   if (keep.contains(k)) continue;
   v.set(ux(k), uy(k), uz(k), HypogeneCaves.Code.AIR);
   dropped++;
  }
  counts[0] = keep.size();
  counts[1] = dropped;
  return keep;
 }

 /** The 6-connected component of the lowest water cell (ties: the smallest key); every other component is a perched puddle. */
 static Set<Long> lowestBasin(Set<Long> water) {
  long lowKey = -1;
  int lowY = Integer.MAX_VALUE;
  for (long k : water) {
   int y = uy(k);
   if (y < lowY || (y == lowY && k < lowKey)) { lowY = y; lowKey = k; }
  }
  var keep = new HashSet<Long>();
  var queue = new ArrayDeque<Long>();
  keep.add(lowKey);
  queue.add(lowKey);
  int[][] step = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
  while (!queue.isEmpty()) {
   long k = queue.poll();
   int x = ux(k), y = uy(k), z = uz(k);
   for (var d : step) {
    long n = pack(x + d[0], y + d[1], z + d[2]);
    if (water.contains(n) && keep.add(n)) queue.add(n);
   }
  }
  return keep;
 }

 /** Test seam for lowestBasin: packs a cell the way the garden code does. */
 static long cellKey(int x, int y, int z) { return pack(x, y, z); }

 private static long pack(int x, int y, int z) { return ((long)(x + 1_000_000) << 40) | ((long)(y + 1024) << 24) | (z + 1_000_000L); }
 private static int ux(long k) { return (int)(k >>> 40) - 1_000_000; }
 private static int uy(long k) { return (int)((k >>> 24) & 0xFFFF) - 1024; }
 private static int uz(long k) { return (int)(k & 0xFFFFFF) - 1_000_000; }

 private static boolean waterColumn(Set<Long> pool, int x, int z, int wy) {
  return pool.contains(pack(x, wy, z));
 }

 /** Sinuous one-block calcite lips on the dry shore of the pool, in arcs with gaps (never a ring). */
 private static int rimstone(HypogeneCaves.Volume v, Hall h, Set<Long> pool) {
  if (pool.isEmpty()) return 0;
  int wy = h.waterTop, placed = 0;
  var set = new ArrayList<int[]>();
  for (int z = h.minZ + 1; z < h.maxZ; z++) {
   for (int x = h.minX + 1; x < h.maxX; x++) {
    if (h.kindAt(x, z) < 2) continue;
    int fl = h.floorAt(x, z);
    if (fl < wy + 1 || fl > wy + 3 || !free(v, x, fl, z) || !solid(v.at(x, fl - 1, z))) continue;
    boolean shore = waterColumn(pool, x + 1, z, wy) || waterColumn(pool, x - 1, z, wy)
     || waterColumn(pool, x, z + 1, wy) || waterColumn(pool, x, z - 1, wy);
    if (!shore) continue;
    if (Noise.value(h.seed ^ 0x61L, x * .16, 0, z * .16) < -.3) continue; // gaps between the arcs
    set.add(new int[]{x, fl, z});
   }
  }
  for (var c : set) { v.set(c[0], c[1], c[2], HypogeneCaves.Code.RIMSTONE); placed++; }
  return placed;
 }

 /** Cave pearls on the floor of the shallow edge of the pool. */
 private static int pearls(HypogeneCaves.Volume v, Hall h, Set<Long> pool) {
  if (pool.isEmpty()) return 0;
  int wy = h.waterTop, placed = 0;
  for (int z = h.minZ; z <= h.maxZ; z++) {
   for (int x = h.minX; x <= h.maxX; x++) {
    if (h.kindAt(x, z) < 2) continue;
    int fl = h.floorAt(x, z);
    int depth = wy - fl + 1;
    if (depth < 1 || depth > 2) continue;
    if (!pool.contains(pack(x, fl, z)) || v.at(x, fl, z) != HypogeneCaves.Code.WATER || !solid(v.at(x, fl - 1, z))) continue;
    // pearls collect in patches of the shallow edge, never an even speckle
    if (Noise.value(h.seed ^ 0x63L, x * .22, 0, z * .22) < .15 || Noise.unit(h.seed ^ 0x62L ^ pack(x, 0, z)) >= .55) continue;
    v.set(x, fl, z, HypogeneCaves.Code.PEARL);
    placed++;
   }
  }
  return placed;
 }

/** Acid condensation leaves a gypsum crust on the roof where it is highest and around the chandeliers: patches, not a sheet. */
 private static void roofCrust(HypogeneCaves.Volume v, Hall h, List<int[]> roots) {
  for (int z = h.minZ; z <= h.maxZ; z++) {
   for (int x = h.minX; x <= h.maxX; x++) {
    if (h.kindAt(x, z) != 2) continue;
    int ce = h.ceilAt(x, z);
    if (v.at(x, ce + 1, z) != HypogeneCaves.Code.HOST || v.at(x, ce, z) == HypogeneCaves.Code.WATER) continue;
    boolean cupola = ce > h.roofY;
    double near = 99;
    for (var r : roots) near = Math.min(near, Math.hypot(r[0] - x, r[2] - z));
    double patch = Noise.value(h.seed ^ 0x64L, x * .25, 0, z * .25);
    if (cupola ? patch > -.4 : near <= 5.5 * (.65 + .35 * patch) && patch > -.3) v.set(x, ce + 1, z, HypogeneCaves.Code.GYPSUM);
   }
  }
 }

 /** Lowest cell a full block of a chandelier may take, and lowest a hanging sprite may take, in the column (x, z). */
 private static int minBody(Hall h, int x, int z) { return Math.max(h.floorAt(x, z), h.waterTop + 1) + 3; }
 private static int minSprite(Hall h, int x, int z) { return Math.max(h.floorAt(x, z), h.waterTop + 1) + 2; }

 /** Whether a full block of a tier may stand at (x, y, z): in the hall proper, free, not already a body cell, clear of the floor. */
 private static boolean bodyOk(HypogeneCaves.Volume v, Hall h, Set<Long> body, int x, int y, int z) {
  return h.kindAt(x, z) >= 2 && free(v, x, y, z) && !body.contains(pack(x, y, z)) && y >= minBody(h, x, z);
 }

 /** Free cells in a column under (x, y0), up to {@code max}: the room a hanging run has. */
 private static int gap(HypogeneCaves.Volume v, Hall h, Set<Long> body, Set<Long> hung, int x, int y0, int z, int max) {
  int n = 0;
  while (n < max) {
   int y = y0 - 1 - n;
   if (!free(v, x, y, z) || y < minSprite(h, x, z) || body.contains(pack(x, y, z)) || hung.contains(pack(x, y, z))) break;
   n++;
  }
  return n;
 }

 private static List<int[]> tiered(HypogeneCaves.Volume v, Hall h, int cx, int ce, int cz, int wanted, long k, int[] tiersOut) {
  int[][] cardinal = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
  var cells = new ArrayList<int[]>();
  var body = new HashSet<Long>();
  var ledges = new ArrayList<List<int[]>>();
  cells.add(new int[]{cx, ce, cz, 0});
  body.add(pack(cx, ce, cz));
  int y = ce - 1, sx = cx, sz = cz;
  if (!bodyOk(v, h, body, sx, y, sz)) return null;
  for (int i = 0; i < wanted; i++) {
   long ki = k ^ (0x1000L * (i + 1));
   var ledge = new ArrayList<int[]>();
   ledge.add(new int[]{sx, y, sz});
   body.add(pack(sx, y, sz));
   int size = 2 + (int)(5 * Noise.unit(ki ^ 1));
   var drift = cardinal[(int)(Noise.unit(ki ^ 2) * 4) & 3];
   for (int att = 0; ledge.size() < size && att < 48; att++) {
    double u = Noise.unit(ki ^ (0x100L + att));
    var from = ledge.get(ledge.size() - 1 - (int)(u * u * ledge.size())); // prefers the newest cells: a limb, not a blob
    var dir = Noise.unit(ki ^ (0x200L + att)) < .5 ? drift : cardinal[(int)(Noise.unit(ki ^ (0x300L + att)) * 4) & 3];
    int nx = from[0] + dir[0], nz = from[2] + dir[1];
    if (bodyOk(v, h, body, nx, y, nz)) { ledge.add(new int[]{nx, y, nz}); body.add(pack(nx, y, nz)); }
   }
   for (var c : ledge) cells.add(new int[]{c[0], c[1], c[2], 0});
   ledges.add(ledge);
   if (i == wanted - 1) break;
   // the post: leaves one of the far cells of this ledge, so the next ledge is offset sideways as well as lower
   int[] post = ledge.get(0);
   double best = -1;
   for (var c : ledge) {
    double d = Math.hypot(c[0] - sx, c[2] - sz) * (.5 + Noise.unit(ki ^ (0x400L + c[0] * 31 + c[2])));
    if (d > best) { best = d; post = c; }
   }
   double up = Noise.unit(ki ^ 5);
   int p = 1 + (up > .4 ? 1 : 0) + (up > .9 ? 1 : 0);
   boolean fits = true;
   for (int j = 1; j <= p + 1 && fits; j++) fits = bodyOk(v, h, body, post[0], y - j, post[2]);
   if (!fits) break; // stop here: the ledges so far stand
   for (int j = 1; j <= p; j++) { cells.add(new int[]{post[0], y - j, post[2], 0}); body.add(pack(post[0], y - j, post[2])); }
   sx = post[0]; sz = post[2]; y = y - p - 1;
  }
  if (ledges.size() < 2) return null;
  tiersOut[0] = ledges.size();
  // Hanging sprites under the ledges. Chain rules (WN-C0b): a blade hangs from a body block and may carry one tip; a helictite
  // hangs from a body block or another helictite, and may end in a tip; a tip hangs from any of them.
  var hung = new HashSet<Long>();
  for (int li = 0; li < ledges.size(); li++) {
   int most = li == ledges.size() - 1 ? 4 : 3;
   for (var c : ledges.get(li)) {
    long kc = k ^ 0x55L ^ pack(c[0], c[1], c[2]);
    int g = gap(v, h, body, hung, c[0], c[1], c[2], most + 1);
    if (g < 1) continue;
    double u = Noise.unit(kc), u2 = Noise.unit(kc ^ 0x77L);
    int y1 = c[1] - 1;
    if (u < .12) continue;
    if (u < .50) {
     cells.add(new int[]{c[0], y1, c[2], 1});
     hung.add(pack(c[0], y1, c[2]));
     if (g >= 2 && u2 < .6) { cells.add(new int[]{c[0], y1 - 1, c[2], 2}); hung.add(pack(c[0], y1 - 1, c[2])); }
    } else if (u < .80) {
     int n = Math.min(g, 1 + (int)(u2 * most));
     for (int j = 0; j < n; j++) { cells.add(new int[]{c[0], y1 - j, c[2], 3}); hung.add(pack(c[0], y1 - j, c[2])); }
     if (n < g && Noise.unit(kc ^ 0x78L) < .5) { cells.add(new int[]{c[0], y1 - n, c[2], 2}); hung.add(pack(c[0], y1 - n, c[2])); }
    } else {
     cells.add(new int[]{c[0], y1, c[2], 2});
     hung.add(pack(c[0], y1, c[2]));
    }
   }
  }
  return cells;
 }

 /** The chandeliers. Rows: x, topY, z, depth (root to the lowest full block, inclusive), ledges, cells. Every cell hangs in a connected chain from the roof. */
 private static List<int[]> chandeliers(HypogeneCaves.Volume v, Hall h) {
  record Cand(int x, int z, int ce, double key) {}
  var cands = new ArrayList<Cand>();
  for (int z = h.minZ; z <= h.maxZ; z++) {
   for (int x = h.minX; x <= h.maxX; x++) {
    if (h.kindAt(x, z) != 2) continue;
    int ce = h.ceilAt(x, z);
    if (!free(v, x, ce, z) || !free(v, x, ce - 1, z) || !solid(v.at(x, ce + 1, z))) continue;
    double key = Noise.unit(h.seed ^ 0x71L ^ pack(x, 0, z)) - .04 * (ce - h.roofY);
    cands.add(new Cand(x, z, ce, key));
   }
  }
  cands.sort(Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x).thenComparingInt(Cand::z));
  int target = MIN_CHANDELIERS + (int)((MAX_CHANDELIERS - MIN_CHANDELIERS + 1) * Noise.unit(h.seed ^ 0x72L));
  var roots = new ArrayList<int[]>();
  var taken = new ArrayList<int[]>();
  for (var c : cands) {
   if (roots.size() >= target) break;
   boolean near = false;
   for (var t : taken) if (sq(t[0] - c.x()) + sq(t[1] - c.z()) < ROOT_SPACING * ROOT_SPACING) { near = true; break; }
   if (near) continue;
   long k = h.seed ^ 0x73L ^ pack(c.x(), 0, c.z());
   // the longest chandeliers hang under the highest roof (cupolas) and over the deepest hall
   int fl = h.floorAt(c.x(), c.z());
   double q = Noise.clamp(.5 * (c.ce() - h.roofY) / (double)CUPOLA_MAX
    + .5 * Noise.clamp((c.ce() - fl - 12) / 14.0, 0, 1), 0, 1);
   int wanted = Math.min(4, 2 + (int)Math.floor(3 * Noise.clamp(.45 * q + .55 * Noise.unit(k ^ 1), 0, .999)));
   List<int[]> cells = null;
   var tiers = new int[1];
   for (int t = wanted; t >= 2 && cells == null; t--) cells = tiered(v, h, c.x(), c.ce(), c.z(), t, k, tiers);
   if (cells == null) continue;
   int low = c.ce();
   for (var cell : cells) {
    if (cell[3] == 0) low = Math.min(low, cell[1]);
    var code = switch (cell[3]) {
     case 0 -> HypogeneCaves.Code.CHANDELIER_BODY;
     case 1 -> HypogeneCaves.Code.CHANDELIER_BLADE;
     case 2 -> HypogeneCaves.Code.CHANDELIER_TIP;
     default -> HypogeneCaves.Code.HELICTITE;
    };
    v.set(cell[0], cell[1], cell[2], code);
   }
   roots.add(new int[]{c.x(), c.ce(), c.z(), c.ce() - low + 1, tiers[0], cells.size()});
   taken.add(new int[]{c.x(), c.z()});
  }
  return roots;
 }

 private static double sq(double x) { return x * x; }
}
