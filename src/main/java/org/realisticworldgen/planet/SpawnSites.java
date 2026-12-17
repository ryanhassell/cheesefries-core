package org.realisticworldgen.planet;

import java.util.*;

/** The ten starts a planet offers, and the one it opens on when the player picks nothing: 4 easy, 3 moderate, 3 hard.
 *
 *  WHY THIS EXISTS. The old picker ranked every cell by distance from the world origin, so the automatic spawn was always
 *  the land nearest (0,0) -- on seed 847 a jungle -- and the three offered regions were the same three archetypes of the
 *  same few cells on every seed. Here candidates are drawn over the WHOLE planet from a sequence derived from the seed, so
 *  each world offers different places, and each is scored on what the player will stand in.
 *
 *  THE PLANET MODEL ONLY. No chunk is generated and no block is read. A candidate is first ranked from the coarse cell
 *  fields (height, slope, climate, river and lake and coast distance), and only the few that rank well are resolved to an
 *  ecoregion zone through {@link Ecoregions}, which is the same zone the biome source turns into the biome the player sees,
 *  so "plains" here means the plains biome rather than a guess from two climate numbers.
 *
 *  The server still verifies the block it stands the player on (PlanetSpawn): this chooses where to look, not where to stand. */
public final class SpawnSites {
    public enum Tier {EASY,MODERATE,HARD}
    /** One offered start. {@code elevation} is absolute (blocks, sea level included), as the picker's recommendation is.
     *  {@code freshBlocks} is how far fresh water is, to the nearest coarse cell, or -1 when none is near. */
    public record Site(int x,int z,int elevation,Tier tier,Ecoregions.Zone zone,String category,String title,String brief,
                       String description,boolean plains,double score,double temperature,int freshBlocks) {}

    private static final int SAMPLES=4500,EASY_POOL=260,MODERATE_POOL=60,HARD_POOL=130;
    private static final long SALT=0x5350_4157_4E31L;
    private final List<Site> sites;
    private final Site defaultSite;
    private final boolean plainsAvailable;
    private SpawnSites(List<Site> sites,Site defaultSite,boolean plainsAvailable) {
        this.sites=sites;this.defaultSite=defaultSite;this.plainsAvailable=plainsAvailable;
    }
    /** Computed once per planet. */
    public static SpawnSites of(PlanetModel model) {
        var held=model.derived(SpawnSites.class);
        return held!=null?held:model.derive(SpawnSites.class,compute(model));
    }
    /** Ten sites: easy first, then moderate, then hard (fewer only on a planet with almost no dry land). */
    public List<Site> sites() {return sites;}
    public List<Site> tier(Tier tier) {return sites.stream().filter(s->s.tier==tier).toList();}
    /** The start for a player who picks nothing: the best easy plains, else the best easy site. */
    public Site defaultSite() {return defaultSite;}
    /** Whether the planet had a plains start to give. False means the default is some other easy ground. */
    public boolean plainsAvailable() {return plainsAvailable;}
    public Site at(int x,int z) {
        for(var s:sites) if(s.x==x&&s.z==z) return s;
        return null;
    }
    /** The sites a search should try for the default start, best first: the default, the other easy sites, then moderate. */
    public List<Site> defaultOrder() {
        var out=new ArrayList<Site>();
        if(defaultSite!=null) out.add(defaultSite);
        for(var s:sites) if(s!=defaultSite&&s.tier==Tier.EASY) out.add(s);
        for(var s:sites) if(s.tier==Tier.MODERATE) out.add(s);
        return out;
    }

    // ---------------------------------------------------------------- candidates

    private record Cand(int cell,int x,int z,double height,double slope,double temp,double moist,int fresh,int coast,int wood,
                        boolean volcanic,PlanetProgress.Ground ground,double jitter) {}
    private static final class Resolved {
        final Cand c;final Ecoregions.Zone zone;final Tier tier;final String category;final double score;final boolean plains;
        final double hardness,elev;
        /** The slot it fills in the ten, once picked: a short-handed tier is filled from a neighbouring kind of ground. */
        Tier slot;
        Resolved(Cand c,Ecoregions.Zone zone,Tier tier,String category,double score,boolean plains,double hardness,double elev) {
            this.c=c;this.zone=zone;this.tier=tier;this.category=category;this.score=score;this.plains=plains;this.hardness=hardness;this.elev=elev;
        }
        double score() {return score;}
        Tier slot() {return slot==null?tier:slot;}
    }

    /** The picker's answer without the per-planet cache: for tests that ask whether it is the same answer twice. */
    static SpawnSites compute(PlanetModel model) {
        List<Resolved> resolved=List.of();
        for(int pass=0;pass<3;pass++) {
            resolved=resolve(model,SAMPLES*(1<<(pass*2)));
            if(resolved.size()>=40) break;
        }
        double spacing=Math.max(1024,model.config.side()/10.0);
        // Spacing is relaxed only while a slot would otherwise be filled with the wrong kind of ground: a start a little nearer
        // to another is better than a moderate forest standing in for an easy plains.
        Picked best=new Picked(List.of(),0);
        for(int relax=0;relax<6;relax++) {
            var attempt=select(model,resolved,relax==5?0:spacing*Math.pow(.75,relax));
            if(attempt.sites.size()>best.sites.size()||attempt.sites.size()==best.sites.size()&&attempt.natural>best.natural) best=attempt;
            if(attempt.sites.size()>=10&&attempt.natural>=10) break;
        }
        List<Site> chosen=best.sites;
        Site def=null;boolean plains=false;
        for(var s:chosen) if(s.tier==Tier.EASY&&s.plains) {def=s;plains=true;break;}
        if(def==null) for(var s:chosen) if(s.tier==Tier.EASY&&EASY.contains(s.zone)) {def=s;break;}
        if(def==null) for(var s:chosen) if(s.tier==Tier.EASY) {def=s;break;}
        if(def==null&&!chosen.isEmpty()) def=chosen.getFirst();
        if(!plains) System.getLogger("realistic_worldgen").log(System.Logger.Level.INFO,
                "[planet] spawn sites: no plains start on this planet; the default is "+(def==null?"none":def.title()+" at "+def.x()+","+def.z()));
        return new SpawnSites(List.copyOf(chosen),def,plains);
    }

    private static List<Resolved> resolve(PlanetModel model,int samples) {
        int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var rng=new SplittableRandom(model.seed*0x9E3779B97F4A7C15L^SALT);
        var seen=new HashSet<Integer>();var cands=new ArrayList<Cand>();
        int draws=Math.min(samples,model.grid.count);
        for(int i=0;i<draws;i++) {
            int cell=rng.nextInt(model.grid.count);
            if(!seen.add(cell)) continue;
            var c=candidate(model,cell,sea,cw);
            if(c!=null) cands.add(c);
        }
        var chosen=new LinkedHashSet<Cand>();
        // The coarse ground is only a hint (a coarse "snow" cell stands under woodland on the ground below its mean height, a
        // coarse "plains" under desert), so the easy pool is not narrowed by it: plains are a few per cent of any planet's land
        // and a pool picked by coarse ground misses most of them. The zone is read for every candidate that is gentle enough.
        chosen.addAll(top(cands,EASY_POOL,c->easyCoarse(c,sea,cw),c->c.slope<=24&&c.height-sea<=90&&!c.volcanic));
        chosen.addAll(top(cands,MODERATE_POOL,c->moderateCoarse(c,sea),c->!hardGround(c,sea)));
        chosen.addAll(top(cands,HARD_POOL,c->-hardness(c,sea,cw),c->true));
        var out=new ArrayList<Resolved>();
        for(var c:chosen) {
            var r=zoneOf(model,c,sea,cw);
            if(r!=null) out.add(r);
        }
        return out;
    }
    private static List<Cand> top(List<Cand> from,int n,java.util.function.ToDoubleFunction<Cand> score,java.util.function.Predicate<Cand> keep) {
        return from.stream().filter(keep).sorted(Comparator.comparingDouble(score)).limit(n).toList();
    }

    private static Cand candidate(PlanetModel model,int cell,int sea,double cw) {
        double h=model.height(cell);
        if(!(h>sea+6&&h<sea+280)||model.drainage.spill(cell)-h>1||model.rivers.contains(cell)||model.lakes.lake(cell)>=0) return null;
        double slope=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(dx!=0||dz!=0)
            slope=Math.max(slope,Math.abs(h-model.height(model.grid.neighbor(cell,dx,dz))));
        if(slope>48) return null;
        double[] at=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        int x=(int)Math.round(at[0]),z=(int)Math.round(at[1]);
        if(!model.glaciers().near(x-160,z-160,x+160,z+160).isEmpty()) return null;
        // Volcanic means standing on a cone's own flank, not anywhere its ash and cover reach: the cover spreads over a large
        // share of a young planet's land and called plains hard country.
        boolean volcanic=false;
        for(var e:model.volcanoes.edifices()) {
            double d=Math.hypot(e.x()-x,e.z()-z);
            if(d<e.radius()*.5) return null;
            if(e.major()&&d<e.radius()*1.15) volcanic=true;
        }
        int fresh=5,coast=5,wood=5;
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++) {
            int ring=Math.max(Math.abs(dx),Math.abs(dz));
            if(ring==0) continue;
            int n=model.grid.neighbor(cell,dx,dz);
            if(ring<fresh&&(model.rivers.contains(n)||model.lakes.lake(n)>=0)) fresh=ring;
            if(ring<coast&&model.height(n)<=sea) coast=ring;
            if(ring<wood&&ring<=2) {
                var g=PlanetProgress.land(model.temperature(n),model.moisture(n));
                if(g==PlanetProgress.Ground.FOREST||g==PlanetProgress.Ground.TAIGA||g==PlanetProgress.Ground.JUNGLE) wood=ring;
            }
        }
        double t=model.temperature(cell),m=model.moisture(cell);
        if(m>=.42&&wood>1) wood=1;
        long hash=(cell+1L)*0x9E3779B97F4A7C15L^model.seed*0xC2B2AE3D27D4EB4FL;hash^=hash>>>31;hash*=0xD6E8FEB86659FD93L;hash^=hash>>>29;
        double jitter=(hash>>>11)*0x1.0p-53;
        return new Cand(cell,x,z,h,slope,t,m,fresh,coast,wood,volcanic,PlanetProgress.land(t,m),jitter);
    }

    private static boolean hardGround(Cand c,int sea) {
        var g=c.ground;
        return g==PlanetProgress.Ground.DESERT||g==PlanetProgress.Ground.SNOW||g==PlanetProgress.Ground.TUNDRA
                ||g==PlanetProgress.Ground.JUNGLE||c.height-sea>140||c.volcanic||c.moist>.8&&c.temp>.25;
    }
    private static double hardness(Cand c,int sea,double cw) {
        return Math.min(c.fresh,5)*4+Math.abs(c.temp-.12)*30+c.slope*.25+Math.max(0,c.height-sea-60)*.15+(c.volcanic?25:0)-c.jitter*6;
    }
    private static double easyCoarse(Cand c,int sea,double cw) {
        return c.slope*2.2+Math.abs(c.temp-.12)*60+Math.abs(c.moist-.40)*35+Math.abs(c.height-sea-22)*.35
                +(c.fresh<=1?0:c.fresh==2?6:c.fresh==3?16:32)+(c.wood<=1?0:c.wood==2?6:18)
                +(c.coast<=1?22:c.coast==2?8:0)+c.jitter*5;
    }
    private static double moderateCoarse(Cand c,int sea) {
        return Math.abs(c.slope-14)*.9+Math.abs(c.temp)*22+Math.abs(c.height-sea-60)*.2+(c.fresh>3?12:0)+(c.coast<=1?10:0)+c.jitter*8;
    }

    // ---------------------------------------------------------------- zones

    private static final Set<Ecoregions.Zone> PLAINS=EnumSet.of(Ecoregions.Zone.COOL_PLAINS,Ecoregions.Zone.COOL_STEPPE);
    private static final Set<Ecoregions.Zone> EASY=EnumSet.of(Ecoregions.Zone.COOL_PLAINS,Ecoregions.Zone.COOL_STEPPE,
            Ecoregions.Zone.COOL_WOODLAND,Ecoregions.Zone.WARM_SAVANNA);
    private static final Set<Ecoregions.Zone> HARD=EnumSet.of(Ecoregions.Zone.WARM_DESERT,Ecoregions.Zone.HOT_DESERT,
            Ecoregions.Zone.HOT_THORN,Ecoregions.Zone.POLAR_FROST,Ecoregions.Zone.POLAR_BARREN,Ecoregions.Zone.POLAR_TUNDRA,
            Ecoregions.Zone.POLAR_SHRUB,Ecoregions.Zone.POLAR_MIRE,Ecoregions.Zone.BOREAL_STEPPE,Ecoregions.Zone.BOREAL_OLD_GROWTH,
            Ecoregions.Zone.MONTANE_SNOW,Ecoregions.Zone.MONTANE_ROCK,Ecoregions.Zone.HOT_RAINFOREST,Ecoregions.Zone.WARM_SWAMP,
            Ecoregions.Zone.MARSH,Ecoregions.Zone.MANGROVE,Ecoregions.Zone.BADLANDS);

    private static Resolved zoneOf(PlanetModel model,Cand c,int sea,double cw) {
        var s=model.column(c.x,c.z);
        if(Double.isFinite(s.water())||s.channelDistance()<2.5||!(s.height()>sea+3)) return null;
        var zone=model.ecoregions().at(c.x,c.z,s).zone();
        if(zone==Ecoregions.Zone.WATER||zone==Ecoregions.Zone.RIPARIAN) return null;
        double elev=s.height()-sea;
        Tier tier;
        if(HARD.contains(zone)||c.volcanic||elev>150) tier=Tier.HARD;
        else if(EASY.contains(zone)&&c.slope<=22&&elev<=85) tier=Tier.EASY;
        else tier=Tier.MODERATE;
        String category=category(zone,c,elev);
        boolean plains=PLAINS.contains(zone)&&tier==Tier.EASY;
        double score=switch(tier) {
            case EASY -> easyCoarse(c,sea,cw)-(plains?14:0)-(zone==Ecoregions.Zone.WARM_SAVANNA?0:2);
            case MODERATE -> moderateCoarse(c,sea);
            case HARD -> -hardness(c,sea,cw);
        };
        return new Resolved(c,zone,tier,category,score,plains,hardness(c,sea,cw),elev);
    }
    private static String category(Ecoregions.Zone z,Cand c,double elev) {
        if(c.volcanic) return "volcanic";
        if(z==Ecoregions.Zone.MONTANE_SNOW||z==Ecoregions.Zone.MONTANE_ROCK||elev>150) return "mountain";
        switch(z) {
            case WARM_DESERT,HOT_DESERT,HOT_THORN,BADLANDS: return "desert";
            case POLAR_FROST,POLAR_BARREN,POLAR_TUNDRA,POLAR_SHRUB,POLAR_MIRE,BOREAL_STEPPE: return "frozen";
            case HOT_RAINFOREST: return "jungle";
            case WARM_SWAMP,MARSH,MANGROVE: return "swamp";
            case BOREAL_OPEN,BOREAL_TAIGA,BOREAL_CLOSED,BOREAL_OLD_GROWTH: return "taiga";
            case COOL_FOREST,COOL_OLD_GROWTH,WARM_FOREST,HOT_FOREST,COOL_WOODLAND: return c.slope>=14?"hills":"forest";
            case MONTANE_WOODLAND,MONTANE_SCRUB: return "hills";
            case WARM_SCRUB,HOT_SAVANNA,WARM_SAVANNA: return c.slope>=14?"hills":"savanna";
            default: return c.slope>=14?"hills":"open";
        }
    }

    // ---------------------------------------------------------------- selection

    private record Picked(List<Site> sites,int natural) {}
    private static Picked select(PlanetModel model,List<Resolved> all,double spacing) {
        var chosen=new ArrayList<Resolved>();
        var easy=all.stream().filter(r->r.tier==Tier.EASY).sorted(Comparator.comparingDouble(Resolved::score)).toList();
        for(var r:easy) if(r.plains&&dry(model,r)) {chosen.add(r);break;}
        pick(model,chosen,easy,Tier.EASY,4,spacing,true);
        pick(model,chosen,all.stream().filter(r->r.tier==Tier.MODERATE).sorted(Comparator.comparingDouble(Resolved::score)).toList(),Tier.MODERATE,3,spacing,true);
        pick(model,chosen,all.stream().filter(r->r.tier==Tier.HARD).sorted(Comparator.comparingDouble(Resolved::score)).toList(),Tier.HARD,3,spacing,true);
        // A planet short of one kind of ground fills the slots from the nearest kind rather than offering fewer starts.
        // Easy is filled from ground that is not hard before any hard ground is used; hard from the hardest there is.
        fill(model,chosen,all,Tier.EASY,4,spacing,Comparator.comparingDouble(r->easyCoarse(r.c,model.config.seaLevel(),model.config.cellWidth())),r->r.tier==Tier.MODERATE);
        fill(model,chosen,all,Tier.MODERATE,3,spacing,Comparator.comparingDouble(r->moderateCoarse(r.c,model.config.seaLevel())),r->r.tier!=Tier.HARD);
        fill(model,chosen,all,Tier.HARD,3,spacing,Comparator.comparingDouble(r->-r.hardness),r->r.tier==Tier.HARD);
        fill(model,chosen,all,Tier.EASY,4,spacing,Comparator.comparingDouble(r->easyCoarse(r.c,model.config.seaLevel(),model.config.cellWidth())),r->true);
        fill(model,chosen,all,Tier.MODERATE,3,spacing,Comparator.comparingDouble(r->moderateCoarse(r.c,model.config.seaLevel())),r->true);
        fill(model,chosen,all,Tier.HARD,3,spacing,Comparator.comparingDouble(r->-r.hardness),r->true);
        var out=new ArrayList<Site>();
        for(var tier:Tier.values()) {
            var list=chosen.stream().filter(r->r.slot()==tier).toList();
            // Easy puts the plains first; the others by score.
            var ordered=new ArrayList<>(list);
            ordered.sort(Comparator.comparing((Resolved r)->!r.plains).thenComparingDouble(Resolved::score));
            for(var r:ordered) out.add(site(model,r,tier));
        }
        return new Picked(out,(int)chosen.stream().filter(r->r.slot()==r.tier).count());
    }

    private static void pick(PlanetModel model,List<Resolved> chosen,List<Resolved> pool,Tier tier,int want,double spacing,boolean diverse) {
        int have=(int)chosen.stream().filter(r->r.slot()==tier).count();
        var categories=new HashMap<String,Integer>();
        for(var r:chosen) if(r.slot()==tier) categories.merge(r.category,1,Integer::sum);
        while(have<want) {
            Resolved best=null;double bestScore=Double.POSITIVE_INFINITY;
            for(var r:pool) {
                if(chosen.contains(r)||!apart(model,chosen,r,spacing)) continue;
                double score=r.score+(diverse?categories.getOrDefault(r.category,0)*(tier==Tier.HARD?30:tier==Tier.EASY?10:22):0);
                if(score<bestScore&&dry(model,r)) {bestScore=score;best=r;}
            }
            if(best==null) return;
            chosen.add(best);best.slot=tier;categories.merge(best.category,1,Integer::sum);have++;
        }
    }
    private static void fill(PlanetModel model,List<Resolved> chosen,List<Resolved> all,Tier tier,int want,double spacing,Comparator<Resolved> order,java.util.function.Predicate<Resolved> allowed) {
        int have=(int)chosen.stream().filter(r->r.slot()==tier).count();
        if(have>=want) return;
        var pool=all.stream().sorted(order).toList();
        for(var r:pool) {
            if(have>=want) return;
            if(!allowed.test(r)||chosen.contains(r)||!apart(model,chosen,r,spacing)||!dry(model,r)) continue;
            chosen.add(r);r.slot=tier;have++;
        }
    }
    private static boolean apart(PlanetModel model,List<Resolved> chosen,Resolved r,double spacing) {
        if(spacing<=0) return chosen.stream().noneMatch(o->o.c.x==r.c.x&&o.c.z==r.c.z);
        for(var o:chosen) {
            double dx=Math.abs(o.c.x-r.c.x),dz=Math.abs(o.c.z-r.c.z);
            if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
                dx=Math.min(dx,model.config.side()-dx);dz=Math.min(dz,model.config.side()-dz);
            }
            if(dx*dx+dz*dz<spacing*spacing) return false;
        }
        return true;
    }
    private static boolean dry(PlanetModel model,Resolved r) {return dryNeighborhood(r.c.x,r.c.z,model);}
    /** The 49-point safety test the spawn search has always used: dry ground and no river channel round a point. */
    public static boolean dryNeighborhood(int px,int pz,PlanetModel model) {
        for(int radius=0;radius<=24;radius+=8)
            for(int dz=-radius;dz<=radius;dz+=8) for(int dx=-radius;dx<=radius;dx+=8) {
                if(Math.max(Math.abs(dx),Math.abs(dz))!=radius) continue;
                var s=model.column(px+dx,pz+dz);
                if(Double.isFinite(s.water())||s.channelDistance()<2.5) return false;
            }
        return true;
    }

    // ---------------------------------------------------------------- words

    static String zoneName(Ecoregions.Zone z) {
        return switch(z) {
            case COOL_PLAINS -> "Plains";case COOL_STEPPE -> "Steppe";case COOL_WOODLAND -> "Open Woodland";
            case COOL_FOREST -> "Forest";case COOL_OLD_GROWTH -> "Old Forest";case WARM_SAVANNA -> "Savanna";
            case WARM_SCRUB -> "Scrubland";case WARM_FOREST -> "Warm Forest";case WARM_SWAMP,MARSH -> "Swamp";
            case MANGROVE -> "Mangrove Coast";case WARM_DESERT,HOT_DESERT -> "Desert";case HOT_THORN -> "Thornland";
            case HOT_SAVANNA -> "Hot Savanna";case HOT_FOREST -> "Tropical Forest";case HOT_RAINFOREST -> "Jungle";
            case BOREAL_STEPPE -> "Cold Steppe";case BOREAL_OPEN -> "Open Taiga";case BOREAL_TAIGA,BOREAL_CLOSED -> "Taiga";
            case BOREAL_OLD_GROWTH -> "Old Taiga";case POLAR_FROST -> "Ice Plain";case POLAR_BARREN,POLAR_TUNDRA,POLAR_SHRUB -> "Tundra";
            case POLAR_MIRE -> "Frozen Mire";case MONTANE_WOODLAND -> "Mountain Woods";case MONTANE_SCRUB -> "Mountain Scrub";
            case MONTANE_SNOW -> "Snowy Peaks";case MONTANE_ROCK -> "Bare Peaks";case BADLANDS -> "Badlands";
            default -> "Open Country";
        };
    }
    private static Site site(PlanetModel model,Resolved r,Tier tier) {
        var c=r.c;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        String base=zoneName(r.zone);
        String title=c.volcanic?"Volcanic "+base:r.category.equals("hills")&&!base.contains("Mountain")&&!base.contains("Peaks")?"Hill "+base:base;
        if(c.fresh<=1&&tier==Tier.EASY&&c.coast>1) title="Riverside "+base;
        else if(tier==Tier.EASY&&r.elev>=45) title="Upland "+base;
        else if(tier==Tier.EASY&&c.coast<=2) title="Coastal "+base;
        int fresh=c.fresh>4?-1:(int)Math.round(c.fresh*cw/8.0)*8;
        String water=fresh<0?"no fresh water near":"fresh water ~"+fresh+" m";
        String wood=c.wood<=1?"trees close":c.wood==2?"trees a walk away":"trees scarce";
        String climate=c.temp<-.3?"cold":c.temp>.45?"hot":c.temp>.28?"warm":c.temp<-.05?"cool":"mild";
        String terrain=c.slope<7?"level ground":c.slope<18?"rolling ground":"steep ground";
        String brief=water.replace("fresh water ","water ").replace("no fresh water near","dry");
        String description=switch(tier) {
            case EASY -> "A gentle start: "+base.toLowerCase(Locale.ROOT)+" on "+terrain+", "+climate+" climate, "+water+", "+wood+".";
            case MODERATE -> "A steadier test: "+base.toLowerCase(Locale.ROOT)+" on "+terrain+", "+climate+" climate, "+water+", "+wood+".";
            case HARD -> "A hard start: "+base.toLowerCase(Locale.ROOT)+(c.volcanic?" under a volcano":"")+" on "+terrain+", "+climate+" climate, "+water+".";
        };
        return new Site(c.x,c.z,(int)Math.round(sea+r.elev),tier,r.zone,r.category,title,brief,description,r.plains,r.score,c.temp,fresh);
    }
}
