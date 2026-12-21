package org.realisticworldgen.planet;

import java.util.*;

/** A10 fault-fed carbonate replacement rooms. */
public final class HypogeneCaves {
 public enum Code { KEEP, HOST, AIR, WATER, GYPSUM, SULFUR,
  // WN-C1, appended: chandelier-garden roles. The model says where they are; WN-C2 chooses the blocks.
  /** Full-block trunk or arm of a chandelier, hung by a connected chain from the roof. */
  CHANDELIER_BODY,
  /** A flat hanging piece directly under a body cell or another hanging piece. */
  CHANDELIER_BLADE,
  /** The lowest hanging piece of a run (selenite tip). */
  CHANDELIER_TIP,
  /** A one-block calcite lip on the dry shore of the mirror pool. */
  RIMSTONE,
  /** A cave pearl on the floor of the shallow pool edge (under water). */
  PEARL,
  /** WN-C2, appended: a helictite strand (a flat twisted-crystal sprite) hung under a chandelier tier or under another strand. */
  HELICTITE }
 private static final Code[] CODES=Code.values();

 public record Body(long id, DeepCaveSources.Source source, double x, double y, double z,
  double axisX, double axisZ, double along, double across, double height, double feederY,
  int minX, int minY, int minZ, int maxX, int maxY, int maxZ, ChandelierGardens.Hall hall) {
  public Body(long id, DeepCaveSources.Source source, double x, double y, double z,
   double axisX, double axisZ, double along, double across, double height, double feederY,
   int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
   this(id, source, x, y, z, axisX, axisZ, along, across, height, feederY, minX, minY, minZ, maxX, maxY, maxZ, null);
  }
  /** Whether this body is a chandelier-garden ballroom (WN-C1). */
  public boolean garden() { return hall != null; }
  public double length() { return y - feederY + 2 * along; }

  public Set<Long> chunks() {
   var result = new HashSet<Long>();
   for (int chunkZ = Math.floorDiv(minZ, 16); chunkZ <= Math.floorDiv(maxZ, 16); chunkZ++) {
    for (int chunkX = Math.floorDiv(minX, 16); chunkX <= Math.floorDiv(maxX, 16); chunkX++) {
     result.add(key(chunkX, chunkZ));
    }
   }
   return Set.copyOf(result);
  }
 }

 static final int ROOF = 8;
 static final int SHELL = 2;
 static final int BIN = 64;
 static final int MAX = 300000;
 final List<Body> bodies;
 final List<Volume> volumes;
 final Map<Long, int[]> bins;
 /** Wall time spent siting, building and furnishing the chandelier gardens (WN-C1), once per planet. */
 public final long gardenNanos;

 public static HypogeneCaves of(PlanetModel model) {
  return model.deriveOnce(HypogeneCaves.class, () -> new HypogeneCaves(model));
 }

 HypogeneCaves(PlanetModel model) {
  var acceptedBodies = new ArrayList<Body>();
  var acceptedVolumes = new ArrayList<Volume>();
  var sources = DeepCaveSources.of(model).sources();
  long t0 = System.nanoTime();
  var built = chandelierGardens(model, sources);
  gardenNanos = System.nanoTime() - t0;
  for (DeepCaveSources.Source source : sources) {
   Volume garden = built.get(source.id());
   if (garden != null) {
    acceptedBodies.add(garden.body);
    acceptedVolumes.add(garden);
    continue;
   }
   Body body = make(source);
   if (body == null) continue;
   Volume volume = new Volume(model, body);
   if (volume.connected()) {
    acceptedBodies.add(body);
    acceptedVolumes.add(volume);
   }
  }
  bodies = List.copyOf(acceptedBodies);
  volumes = List.copyOf(acceptedVolumes);
  bins = index(bodies);
 }

 /** WN-C1: the chandelier gardens, one per qualifying source, at most one per 4 km, else ONE best-site fallback. */
 private static Map<Long, Volume> chandelierGardens(PlanetModel model, List<DeepCaveSources.Source> sources) {
  var result = new HashMap<Long, Volume>();
  int[] why = new int[6];
  for (var plan : ChandelierGardens.plans(model, sources, false, why)) tryGarden(model, plan, result);
  if (result.isEmpty()) {
   for (var plan : ChandelierGardens.plans(model, sources, true, why)) {
    if (tryGarden(model, plan, result)) break;
   }
  }
  return result;
 }

 private static boolean tryGarden(PlanetModel model, ChandelierGardens.Plan plan, Map<Long, Volume> result) {
  var s = plan.source();
  for (var other : result.values()) {
   var o = other.body.source();
   if (Math.hypot(o.x() - s.x(), o.z() - s.z()) < ChandelierGardens.SPACING) return false;
  }
  Body body = ChandelierGardens.body(model, plan);
  if (body == null) return false;
  Volume volume = new Volume(model, body);
  if (volume.furnished == null || !volume.connected()) return false;
  result.put(s.id(), volume);
  return true;
 }

 /** The accepted chandelier gardens (WN-C1). */
 public List<Body> gardens() { return bodies.stream().filter(Body::garden).toList(); }

 /** What furnishing the given garden body produced (roots, rimstone, pearls, pool); null for an ordinary body. */
 public ChandelierGardens.Furnished furnished(Body body) {
  for (int i = 0; i < bodies.size(); i++) if (bodies.get(i) == body) return volumes.get(i).furnished;
  return null;
 }

 static Body make(DeepCaveSources.Source s) {
  double along = 15 + 10 * Noise.unit(s.id() ^ 1);
  double across = 9 + 6 * Noise.unit(s.id() ^ 2);
  double height = 9 + 7 * Noise.unit(s.id() ^ 3);
  double rise = 12 + 12 * Noise.unit(s.id() ^ 4);
  double x = s.x() + s.axisX() * along * .35;
  double z = s.z() + s.axisZ() * along * .35;
  double y = s.y() + rise;
  double radiusX = Math.abs(s.axisX()) * along + Math.abs(s.axisZ()) * across + SHELL;
  double radiusZ = Math.abs(s.axisZ()) * along + Math.abs(s.axisX()) * across + SHELL;
  int minX = (int)Math.floor(Math.min(x - radiusX, s.x() - 5));
  int maxX = (int)Math.ceil(Math.max(x + radiusX, s.x() + 5));
  int minZ = (int)Math.floor(Math.min(z - radiusZ, s.z() - 5));
  int maxZ = (int)Math.ceil(Math.max(z + radiusZ, s.z() + 5));
  int minY = (int)Math.floor(s.y() - 5);
  int maxY = (int)Math.ceil(y + height + SHELL);

  long sizeX = (long)maxX - minX + 1;
  long sizeY = (long)maxY - minY + 1;
  long sizeZ = (long)maxZ - minZ + 1;
  if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0 || sizeX > MAX || sizeZ > MAX) return null;
  long plane = sizeX * sizeZ;
  if (plane > MAX || sizeY > MAX / plane) return null;
  return new Body(s.id(), s, x, y, z, s.axisX(), s.axisZ(), along, across, height,
   s.y(), minX, minY, minZ, maxX, maxY, maxZ);
 }
 static final class Volume {
  final Body body;
  final int sizeX;
  final int sizeY;
  final int sizeZ;
  final int plane;
  final byte[] codes;
  ChandelierGardens.Furnished furnished;

  Volume(PlanetModel model, Body body) {
   this.body = body;
   sizeX = body.maxX() - body.minX() + 1;
   sizeY = body.maxY() - body.minY() + 1;
   sizeZ = body.maxZ() - body.minZ() + 1;
   plane = sizeX * sizeZ;
   codes = new byte[plane * sizeY];

   int[] ground = new int[plane];
   Lithology.Profile[] profiles = new Lithology.Profile[plane];
   // The ground height is resolved lazily, once per column that can actually become hollow (a garden's box is large).
   Arrays.fill(ground, Integer.MIN_VALUE);
   for (int y = body.minY(); y <= body.maxY(); y++) {
    for (int z = body.minZ(); z <= body.maxZ(); z++) {
     for (int x = body.minX(); x <= body.maxX(); x++) {
      fill(model, ground, profiles, x, y, z);
     }
    }
   }
   sealHeadWater();
   if (body.garden()) furnished = ChandelierGardens.furnish(this);
  }

  void set(int x, int y, int z, Code code) { codes[index(x, y, z)] = (byte)code.ordinal(); }

  private void fill(PlanetModel model, int[] ground, Lithology.Profile[] profiles, int x, int y, int z) {
   double[] distances = distances(x + .5, y + .5, z + .5);
   boolean interior = distances[0] <= 1 || distances[1] <= 2.7;
   boolean shell = distances[0] <= 1 + SHELL / Math.min(body.across(), body.height())
    || distances[1] <= 2.7 + SHELL;
   if (!shell) return;

   Code result = interior ? Code.AIR : Code.HOST;
   int column = column(x, z);
   if (interior) {
    if (ground[column] == Integer.MIN_VALUE) ground[column] = model.column(x, z).top(model.config.seaLevel());
    if (y > ground[column] - ROOF) result = Code.HOST;
    else {
     // A profile is the stratigraphic column at this X/Z. Resolve it lazily once for each column that can actually
     // become hollow, preserving the exact x+.5,z+.5 authority without rebuilding the regional profile at every Y.
     Lithology.Profile profile = profiles[column];
     if (profile == null) profiles[column] = profile = model.lithology.profile(x + .5, z + .5);
     if (SolubleBeds.species(profile.at(y + .5)) != SolubleBeds.Species.CARBONATE) result = Code.HOST;
    }
    if (result == Code.AIR && y + .5 <= body.source().head() - .3) result = Code.WATER;
   }
   codes[index(x, y, z)] = (byte)result.ordinal();
  }

  private void sealHeadWater() {
   byte[] unresolved = codes.clone();
   for (int y = body.minY(); y <= body.maxY(); y++) {
    for (int z = body.minZ(); z <= body.maxZ(); z++) {
     for (int x = body.minX(); x <= body.maxX(); x++) {
      int index = index(x, y, z);
      if (unresolved[index] != Code.WATER.ordinal()) continue;
      for (int[] offset : SEALED_SIDES) {
       Code neighbor = get(x + offset[0], y + offset[1], z + offset[2], unresolved);
       if (neighbor == Code.AIR || neighbor == Code.KEEP) {
        codes[index] = (byte)mineral(x, y, z).ordinal();
        break;
       }
      }
     }
    }
   }
  }

  double[] distances(double x, double y, double z) {
   if (body.garden()) return new double[]{hallMetric(x, y, z), feederDistance(x, y, z)};
   double dx = x - body.x();
   double dz = z - body.z();
   double along = dx * body.axisX() + dz * body.axisZ();
   double across = -dx * body.axisZ() + dz * body.axisX();
   double room = Math.sqrt(sq(along / body.along()) + sq(across / body.across())
    + sq((y - body.y()) / body.height()));

   return new double[]{room, feederDistance(x, y, z)};
  }

  private double feederDistance(double x, double y, double z) {
   double edgeX = body.x() - body.source().x();
   double edgeY = body.y() - body.feederY();
   double edgeZ = body.z() - body.source().z();
   double denominator = sq(edgeX) + sq(edgeY) + sq(edgeZ);
   double progress = denominator == 0 ? 0 : Math.clamp(
    ((x - body.source().x()) * edgeX + (y - body.feederY()) * edgeY
     + (z - body.source().z()) * edgeZ) / denominator, 0, 1);
   return Math.sqrt(sq(x - body.source().x() - progress * edgeX)
    + sq(y - body.feederY() - progress * edgeY)
    + sq(z - body.source().z() - progress * edgeZ));
  }

  /** The garden's room metric in the shape fill() and connected() read: .5 core, .9 inside, a value just inside the shell cut. */
  private double hallMetric(double x, double y, double z) {
   int zone = body.hall().zone((int)Math.floor(x), (int)Math.floor(y), (int)Math.floor(z));
   return switch (zone) {
    case 0 -> .5;
    case 1 -> .9;
    case 2 -> 1 + .5 * SHELL / Math.min(body.across(), body.height());
    default -> 9;
   };
  }

  Code mineral(int x, int y, int z) {
   // Sulfur is a sparse visual heuristic at the strongest heat/venting proxy sites, not a chemistry simulation.
   boolean sulfur = body.source().dissolutionPotential() > .65
    && Noise.unit(body.id() ^ ((long)x * 31) ^ ((long)y * 131) ^ z) < .16;
   return sulfur ? Code.SULFUR : Code.GYPSUM;
  }

  boolean connected() {
   boolean[] passable = new boolean[codes.length];
   boolean[] seen = new boolean[codes.length];
   int start = -1;
   int end = -1;
   int roomCells = 0;
   double sourceDistance = Double.POSITIVE_INFINITY;
   double roomDistance = Double.POSITIVE_INFINITY;
   for (int y = body.minY(); y <= body.maxY(); y++) {
    for (int z = body.minZ(); z <= body.maxZ(); z++) {
     for (int x = body.minX(); x <= body.maxX(); x++) {
      int index = index(x, y, z);
      if (!isNavigable(index)) continue;
      passable[index] = true;
      double[] distances = distances(x + .5, y + .5, z + .5);
      double fromSource = sq(x + .5 - body.source().x())
       + sq(y + .5 - body.feederY()) + sq(z + .5 - body.source().z());
      if (distances[1] <= 3.2 && fromSource < sourceDistance) {
       sourceDistance = fromSource;
       start = index;
      }
      if (distances[0] <= .75) {
       roomCells++;
       double fromRoom = sq(x + .5 - body.x()) + sq(y + .5 - body.y())
        + sq(z + .5 - body.z());
       if (fromRoom < roomDistance) {
        roomDistance = fromRoom;
        end = index;
       }
      }
     }
    }
   }
   if (start < 0 || end < 0 || start == end || sourceDistance > 25 || roomCells < 100) {
    return false;
   }
   return reaches(start, end, passable, seen);
  }

  private boolean isNavigable(int index) {
   Code current = CODES[codes[index]];
   if (current == Code.WATER) return true; // A submerged feeder can be swum one block high.
   if (current != Code.AIR) return false;
   int localY = index / plane;
   return localY + 1 < sizeY && CODES[codes[index + plane]] == Code.AIR;
  }

  private boolean reaches(int start, int end, boolean[] passable, boolean[] seen) {
   int[] queue = new int[passable.length];
   int take = 0;
   int put = 1;
   queue[0] = start;
   seen[start] = true;
   while (take < put) {
    int current = queue[take++];
    if (current == end) return true;
    int localY = current / plane;
    int horizontal = current % plane;
    int localZ = horizontal / sizeX;
    int localX = horizontal % sizeX;
    if (localX > 0) put = add(current - 1, passable, seen, queue, put);
    if (localX + 1 < sizeX) put = add(current + 1, passable, seen, queue, put);
    if (localZ > 0) put = add(current - sizeX, passable, seen, queue, put);
    if (localZ + 1 < sizeZ) put = add(current + sizeX, passable, seen, queue, put);
    if (localY > 0) put = add(current - plane, passable, seen, queue, put);
    if (localY + 1 < sizeY) put = add(current + plane, passable, seen, queue, put);
   }
   return false;
  }

  int column(int x, int z) { return (z - body.minZ()) * sizeX + x - body.minX(); }
  int index(int x, int y, int z) { return (y - body.minY()) * plane + column(x, z); }

  Code get(int x, int y, int z, byte[] source) {
   if (x < body.minX() || x > body.maxX() || y < body.minY() || y > body.maxY()
    || z < body.minZ() || z > body.maxZ()) return Code.KEEP;
   return CODES[source[index(x, y, z)]];
  }

  Code at(int x, int y, int z) { return get(x, y, z, codes); }
 }
 public List<Body> bodies() { return bodies; }

 public boolean touches(int minX, int minZ) {
  return ids(minX, minZ, minX + 15, minZ + 15).length > 0;
 }

 public boolean owns(int x, int y, int z) { return code(x, y, z) != Code.KEEP; }

 public boolean claims(int x, int y, int z) {
  Code result = code(x, y, z);
  return result == Code.AIR || result == Code.WATER;
 }

 public Code code(int x, int y, int z) {
  int[] candidates=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
  if(candidates==null) return Code.KEEP;
  Code shell = Code.KEEP;
  for (int i : candidates) {
   Code candidate = volumes.get(i).at(x, y, z);
   if (candidate == Code.AIR || candidate == Code.WATER) return candidate;
   if (candidate != Code.KEEP && shell == Code.KEEP) shell = candidate;
  }
  return shell;
 }

 /** Conservative owned vertical interval for a column, excluding unrelated bodies in the same spatial bin. */
 public int[] bounds(int x,int z) {
  int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
  for(int i:ids(x,z,x,z)) {Body b=bodies.get(i);lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}
  return lo>hi?CaveRegistry.EMPTY:new int[]{lo,hi};
 }

 public int[] hollowSpans(int x, int z) {
  var spans = new ArrayList<Integer>();
  int minY = Integer.MAX_VALUE;
  int maxY = Integer.MIN_VALUE;
  for (int i : ids(x, z, x, z)) {
   minY = Math.min(minY, bodies.get(i).minY());
   maxY = Math.max(maxY, bodies.get(i).maxY());
  }
  if (minY > maxY) return CaveRegistry.EMPTY;
  int start = Integer.MIN_VALUE;
  for (int y = minY; y <= maxY + 1; y++) {
   Code candidate = y <= maxY ? code(x, y, z) : Code.KEEP;
   boolean hollow = candidate == Code.AIR || candidate == Code.WATER;
   if (hollow && start == Integer.MIN_VALUE) start = y;
   if (!hollow && start != Integer.MIN_VALUE) {
    spans.add(start);
    spans.add(y - 1);
    start = Integer.MIN_VALUE;
   }
  }
  return spans.stream().mapToInt(Integer::intValue).toArray();
 }

 public void forEachShielded(int minX, int minZ, Shield output) {
  // Resolve the sorted union once. Filtering the same body boxes per column
  // preserves the original Z, X, body, Y visit order, including overlaps.
  int[] candidates = ids(minX, minZ, minX + 15, minZ + 15);
  if (candidates.length == 0) return;
  for (int z = minZ; z < minZ + 16; z++) {
   for (int x = minX; x < minX + 16; x++) {
    for (int i : candidates) {
     Body body = bodies.get(i);
     if (x < body.minX() || x > body.maxX() || z < body.minZ() || z > body.maxZ()) continue;
     for (int y = body.minY(); y <= body.maxY(); y++) {
      if (volumes.get(i).at(x, y, z) != Code.KEEP) output.set(x, y, z);
     }
    }
   }
  }
 }

 public interface Shield { void set(int x, int y, int z); }
 int[] ids(int x0, int z0, int x1, int z1) {
  // Most chunk and shield queries are wholly inside an unoccupied bin.
  int bx = Math.floorDiv(x0, BIN), bz = Math.floorDiv(z0, BIN);
  if (bx == Math.floorDiv(x1, BIN) && bz == Math.floorDiv(z1, BIN)
    && !bins.containsKey(key(bx, bz))) return CaveRegistry.EMPTY;
  var found = new TreeSet<Integer>();
  for (int binZ = Math.floorDiv(z0, BIN); binZ <= Math.floorDiv(z1, BIN); binZ++) {
   for (int binX = Math.floorDiv(x0, BIN); binX <= Math.floorDiv(x1, BIN); binX++) {
    int[] entries = bins.get(key(binX, binZ));
    if (entries != null) {
     for (int entry : entries) {
      Body body = bodies.get(entry);
      if (body.minX() <= x1 && body.maxX() >= x0 && body.minZ() <= z1 && body.maxZ() >= z0) {
       found.add(entry);
      }
     }
    }
   }
  }
  return found.stream().mapToInt(Integer::intValue).toArray();
 }

 static Map<Long, int[]> index(List<Body> bodies) {
  var mutable = new HashMap<Long, List<Integer>>();
  for (int i = 0; i < bodies.size(); i++) {
   Body body = bodies.get(i);
   for (int binZ = Math.floorDiv(body.minZ(), BIN); binZ <= Math.floorDiv(body.maxZ(), BIN); binZ++) {
    for (int binX = Math.floorDiv(body.minX(), BIN); binX <= Math.floorDiv(body.maxX(), BIN); binX++) {
     mutable.computeIfAbsent(key(binX, binZ), ignored -> new ArrayList<>()).add(i);
    }
   }
  }
  var result = new HashMap<Long, int[]>();
  mutable.forEach((key, values) -> result.put(key,
   values.stream().mapToInt(Integer::intValue).toArray()));
  return Map.copyOf(result);
 }

 static int add(int value, boolean[] passable, boolean[] seen, int[] queue, int size) {
  if (passable[value] && !seen[value]) {
   seen[value] = true;
   queue[size++] = value;
  }
  return size;
 }

 static final int[][]SEALED_SIDES={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}};
 static double sq(double x){return x*x;}
 static long key(int x,int z){return(long)x<<32^(z&0xffffffffL);}
}
