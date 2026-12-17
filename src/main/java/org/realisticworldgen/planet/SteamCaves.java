package org.realisticworldgen.planet;

import java.util.*;

/** B5 shallow steam conduits tied to persisted geysers and the real groundwater head. */
public final class SteamCaves {
    public enum Block {KEEP,AIR,WATER,SHELL,FLOOR;public boolean hollow(){return this==AIR||this==WATER;}}
    public enum Reject {HEAD,STRUCTURE,MOUTH,COVER,HOST,WATER,ROUTE,SPACING}
    public record Cell(int x,int y,int z) {}
    public record Witness(Reject reason,int field,int geyser,double x,double z,double head,int ground,String detail) {}
    public record Stats(int geysers,int spouters,int accepted,Map<Reject,Integer> rejected,List<Witness> witnesses) {}
    private record Validation(Reject reason,String detail) {}
    public record Body(long id,int field,int geyser,int fissure,SulfurFlats.Source source,double heat,double district,
                       double head,double ventX,double ventZ,double mouthX,double mouthZ,int ground,double axisX,double axisZ,double length,double radius,
                       double backX,double backZ,int backY,int minX,int minY,int minZ,int maxX,int maxY,int maxZ,Set<Cell> route,Set<Cell> ventRoute) {
        public Set<Long> chunks(){var out=new HashSet<Long>();for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)out.add(CaveRegistry.chunk(cx,cz));return Set.copyOf(out);}
    }
    private static final int ROOF=5,MIN_Y=-54,MAX_LENGTH=42;
    private static final double MAX_RADIUS=7;
    /**
     * Conservative horizontal reach from the persisted spouter to every possible body cell. The mouth search is capped
     * by {@link Fumaroles#VENT_REACH}; the route can then extend by less than {@code MAX_LENGTH + 8}; and the chamber's
     * rotated long radius plus its sealing neighbor is less than twelve blocks. This gate reads only persisted geysers
     * and therefore avoids constructing every Steam body for chunks which cannot possibly contain one.
     */
    public static final int PRECURSOR_REACH=Fumaroles.VENT_REACH+MAX_LENGTH+8+12;
    private static final long SALT=0xB5_57EA4_CA7EL;
    private final PlanetModel model;private final int sea;private final List<Body> bodies;private final Map<Long,List<Body>> byChunk=new HashMap<>();private final Stats stats;

    public static SteamCaves of(PlanetModel model){var held=model.derived(SteamCaves.class);return held!=null?held:model.derive(SteamCaves.class,new SteamCaves(model));}
    public static boolean mayTouch(PlanetModel model,int minX,int minZ) {
        int maxX=minX+15,maxZ=minZ+15;
        int sourceReach=PRECURSOR_REACH+GeyserBasins.MAX_FIELD_REACH;
        if(!GeyserBasins.maySourceNear(model,minX-sourceReach,minZ-sourceReach,maxX+sourceReach,maxZ+sourceReach))return false;
        for(var field:GeyserBasins.of(model).fields()) for(var geyser:field.geysers()) if(geyser.spouter()) {
            if(geyser.x()+PRECURSOR_REACH>=minX&&geyser.x()-PRECURSOR_REACH<=maxX
                    &&geyser.z()+PRECURSOR_REACH>=minZ&&geyser.z()-PRECURSOR_REACH<=maxZ) return true;
        }
        return false;
    }
    private SteamCaves(PlanetModel model){
        this.model=model;sea=model.config.seaLevel();var table=WaterTable.of(model);var structure=Structure.of(model);
        var made=new ArrayList<Body>();var rejected=new EnumMap<Reject,Integer>(Reject.class);var witnesses=new ArrayList<Witness>();int geysers=0,spouters=0;
        for(var field:GeyserBasins.of(model).fields())for(var geyser:field.geysers()){
            geysers++;if(!geyser.spouter())continue;spouters++;
            int vx=(int)Math.floor(geyser.x()),vz=(int)Math.floor(geyser.z());int ventGround=model.column(vx,vz).top(sea);
            double head=table.headAt(geyser.x(),geyser.z());if(!Double.isFinite(head)||head>=ventGround-2||ventGround-head>MAX_LENGTH-7){reject(rejected,witnesses,Reject.HEAD,field,geyser,head,ventGround,"finite head must be 2.."+(MAX_LENGTH-7)+" blocks below vent ground; delta="+(ventGround-head));continue;}
            int backY=(int)Math.ceil(head)+1;var fabric=structure.at(geyser.x(),backY+2,geyser.z());if(!fabric.faulted()&&!fabric.bedValid()){reject(rejected,witnesses,Reject.STRUCTURE,field,geyser,head,ventGround,"no mapped fault or valid bedding at Y "+(backY+2));continue;}
            double ax=fabric.faulted()?fabric.faultX():fabric.jointPrimaryX(),az=fabric.faulted()?fabric.faultZ():fabric.jointPrimaryZ();
            int positive=directionScore(geyser.x(),geyser.z(),backY,ax,az),negative=directionScore(geyser.x(),geyser.z(),backY,-ax,-az);
            if(negative>positive||negative==positive&&Noise.unit(geyser.seed()^1)<.5){ax=-ax;az=-az;}
            double[] mouth=mouth(field,geyser,ax,az);if(mouth==null){reject(rejected,witnesses,Reject.MOUTH,field,geyser,head,ventGround,"no dry unclaimed structural-ray mouth within min(VENT_REACH, field radius + 12)");continue;}
            double mx=mouth[0],mz=mouth[1];int ground=model.column((int)Math.floor(mx),(int)Math.floor(mz)).top(sea);
            int depth=ground-backY;if(depth<5||depth>MAX_LENGTH-7){reject(rejected,witnesses,Reject.HEAD,field,geyser,head,ground,"side-mouth ground to dry back Y depth="+depth);continue;}double length=depth+7+8*Noise.unit(geyser.seed()^SALT);
            double bx=mx+ax*length,bz=mz+az*length;
            int backGround=model.column((int)Math.floor(bx),(int)Math.floor(bz)).top(sea);if(backGround-backY<ROOF+5){reject(rejected,witnesses,Reject.COVER,field,geyser,head,ground,"back "+(int)Math.floor(bx)+","+(int)Math.floor(bz)+" cover="+(backGround-backY)+" needs "+(ROOF+5));continue;}
            double radius=4.5+(MAX_RADIUS-4.5)*Noise.unit(geyser.seed()^2);var route=route(mx,mz,ground-1,bx,bz,backY);
            // The feeder descends from the persisted vent to the replacement chamber. It does not run laterally one block
            // under the whole basin surface; the separate access route rises from the same chamber to the dry side mouth.
            var ventRoute=route(geyser.x(),geyser.z(),ventGround-2,bx,bz,backY);
            // The chamber's long axis is radius*sqrt(1.7), not radius. Keep the full analytic chamber and one
            // discrete sealing neighbor inside the published bounds in every orientation.
            double horizontalReach=radius*Math.sqrt(1.7)+2;
            int minX=(int)Math.floor(Math.min(Math.min(geyser.x(),mx),bx)-horizontalReach),maxX=(int)Math.ceil(Math.max(Math.max(geyser.x(),mx),bx)+horizontalReach);
            int minZ=(int)Math.floor(Math.min(Math.min(geyser.z(),mz),bz)-horizontalReach),maxZ=(int)Math.ceil(Math.max(Math.max(geyser.z(),mz),bz)+horizontalReach);
            int minY=Math.max(MIN_Y,backY-6),maxY=Math.max(ground,ventGround)+1;
            long id=Noise.mix(model.seed^SALT^field.seed()^(long)geyser.id()*0x9E3779B97F4A7C15L);
            var body=new Body(id,field.id(),geyser.id(),geyser.fissure(),field.source(),field.heat(),field.district(),head,
                    geyser.x(),geyser.z(),mx,mz,ground,ax,az,length,radius,bx,bz,backY,minX,minY,minZ,maxX,maxY,maxZ,route,ventRoute);
            var validation=validate(body);if(validation!=null){reject(rejected,witnesses,validation.reason,field,geyser,head,ground,validation.detail);continue;}
            boolean near=false;for(var old:made)if(overlaps(old,body)){near=true;break;}if(near){reject(rejected,witnesses,Reject.SPACING,field,geyser,head,ground,"conservative volume overlaps an accepted body");continue;}
            made.add(body);
        }
        bodies=List.copyOf(made);for(var body:bodies)for(long chunk:body.chunks())byChunk.computeIfAbsent(chunk,k->new ArrayList<>()).add(body);
        stats=new Stats(geysers,spouters,bodies.size(),Map.copyOf(rejected),List.copyOf(witnesses));
    }
    private static void reject(Map<Reject,Integer> rejected,List<Witness> witnesses,Reject why,GeyserBasins.Field field,GeyserBasins.Geyser geyser,double head,int ground,String detail){
        rejected.merge(why,1,Integer::sum);long held=witnesses.stream().filter(w->w.reason==why).count();if(held<3)witnesses.add(new Witness(why,field.id(),geyser.id(),geyser.x(),geyser.z(),head,ground,detail));
    }
    private int directionScore(double x,double z,int y,double ax,double az){int score=0;for(int distance:new int[]{12,20,28,36})if(competent(model.lithology.unit(x+ax*distance,z+az*distance,y+.5)))score++;return score;}
    private double[] mouth(GeyserBasins.Field field,GeyserBasins.Geyser geyser,double ax,double az){
        // Search out to the actual basin's scale, capped by the same shallow hydrothermal reach used by surface vents.
        // Structural across/along rays keep the entrance tied to this conduit; no unrelated radial noise is introduced.
        int limit=(int)Math.ceil(Math.min(Fumaroles.VENT_REACH,Math.max(12,field.radius()+12)));double[][] rays={{-az,ax},{az,-ax},{ax,az},{-ax,-az}};
        for(int reach=4;reach<=limit;reach+=2)for(var ray:rays){double x=geyser.x()+ray[0]*reach,z=geyser.z()+ray[1]*reach;var column=model.column((int)Math.floor(x),(int)Math.floor(z));
            if(!GeyserBasins.of(model).claims(field,(int)Math.floor(x),(int)Math.floor(z))&&!Double.isFinite(column.water())&&!Double.isFinite(column.fallingWater()))return new double[]{x,z};}
        return null;
    }
    private static boolean overlaps(Body a,Body b){return a.minX<=b.maxX&&a.maxX>=b.minX&&a.minY<=b.maxY&&a.maxY>=b.minY&&a.minZ<=b.maxZ&&a.maxZ>=b.minZ;}
    private static Set<Cell> route(double x0,double z0,int y0,double x1,double z1,int y1){
        int steps=Math.max(1,(int)Math.ceil(Math.hypot(x1-x0,z1-z0)));var out=new LinkedHashSet<Cell>();
        int x=(int)Math.floor(x0),z=(int)Math.floor(z0),y=y0;addRoute(out,x,y,z);
        for(int i=1;i<=steps;i++){double q=i/(double)steps;int tx=(int)Math.floor(Noise.lerp(x0,x1,q)),tz=(int)Math.floor(Noise.lerp(z0,z1,q)),ty=(int)Math.floor(Noise.lerp(y0,y1,q));
            while(x!=tx){x+=Integer.signum(tx-x);addRoute(out,x,y,z);}while(z!=tz){z+=Integer.signum(tz-z);addRoute(out,x,y,z);}while(y!=ty){y+=Integer.signum(ty-y);addRoute(out,x,y,z);}}
        return Set.copyOf(out);
    }
    private static void addRoute(Set<Cell> out,int x,int y,int z){out.add(new Cell(x,y,z));out.add(new Cell(x,y+1,z));}
    private Validation validate(Body body){
        for(var cell:body.route){var code=raw(body,cell.x,cell.y,cell.z);if(code!=Block.AIR)return new Validation(Reject.ROUTE,"retained route "+cell+" resolves "+code+" at head "+body.head);}
        var seen=new HashSet<Cell>();var queue=new ArrayDeque<Cell>();var first=new Cell((int)Math.floor(body.mouthX),body.ground-1,(int)Math.floor(body.mouthZ));seen.add(first);queue.add(first);
        int[][] sides={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!queue.isEmpty()){var cell=queue.removeFirst();for(var d:sides){var next=new Cell(cell.x+d[0],cell.y+d[1],cell.z+d[2]);if(raw(body,next.x,next.y,next.z)==Block.AIR&&seen.add(next))queue.add(next);}}
        boolean back=seen.stream().anyMatch(c->Math.hypot(c.x+.5-body.backX,c.z+.5-body.backZ)<=body.radius*.65&&c.y>=body.backY);
        if(!back)return new Validation(Reject.ROUTE,"final AIR component from side mouth does not reach back "+body.backX+","+body.backY+","+body.backZ);
        int water=0;for(int y=body.minY;y<=body.maxY;y++)if(raw(body,(int)Math.floor(body.backX),y,(int)Math.floor(body.backZ))==Block.WATER)water++;if(water==0)return new Validation(Reject.HEAD,"head "+body.head+" authors no WATER in back chamber");
        int[][] wetFaces={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}};
        for(int z=body.minZ;z<=body.maxZ;z++)for(int x=body.minX;x<=body.maxX;x++)for(int y=body.minY;y<=body.maxY;y++)
            if(raw(body,x,y,z)==Block.WATER)for(var d:wetFaces) {
                var face=raw(body,x+d[0],y+d[1],z+d[2]);
                if(face!=Block.WATER&&face!=Block.SHELL&&face!=Block.FLOOR)
                    return new Validation(Reject.WATER,"source-water face "+x+","+y+","+z+" meets "+face
                            +" at "+(x+d[0])+","+(y+d[1])+","+(z+d[2]));
            }
        // The dry side mouth is the accessible opening; the persisted geyser feeder stays capped by its later solid vent.
        // Cover grows away from both throat neighborhoods until the full protected roof applies. Standing natural water is never tunneled.
        for(int z=body.minZ;z<=body.maxZ;z++)for(int x=body.minX;x<=body.maxX;x++){
            int highest=Integer.MIN_VALUE;for(int y=body.minY;y<=body.maxY;y++)if(raw(body,x,y,z).hollow())highest=Math.max(highest,y);
            if(highest==Integer.MIN_VALUE)continue;double mouthDistance=Math.hypot(x+.5-body.mouthX,z+.5-body.mouthZ),ventDistance=Math.hypot(x+.5-body.ventX,z+.5-body.ventZ);var column=model.column(x,z);
            if(mouthDistance>2&&ventDistance>2&&(Double.isFinite(column.water())||Double.isFinite(column.fallingWater())))return new Validation(Reject.WATER,"hollow column "+x+","+z+" intersects standing/falling surface water");
            double protectedDistance=Math.min(Math.max(0,mouthDistance-1.5),Math.max(0,ventDistance-2.5));
            int required=(int)Math.min(ROOF,Math.floor(protectedDistance));if(column.top(sea)-highest<required)return new Validation(Reject.COVER,"column "+x+","+z+" top="+column.top(sea)+" highest="+highest+" cover="+(column.top(sea)-highest)+" needs "+required);
            var profile=model.lithology.profile(x,z);
            for(int y=body.minY;y<=body.maxY;y++)if(raw(body,x,y,z)!=Block.KEEP&&y<column.top(sea)-1&&!competent(profile.at(y)))return new Validation(Reject.HOST,"voxel "+x+","+y+","+z+" lies in weak "+profile.at(y));
        }
        return null;
    }
    public List<Body> bodies(){return bodies;}public Stats stats(){return stats;}
    public List<Body> nearChunk(int minX,int minZ){if(Math.floorMod(minX,16)!=0||Math.floorMod(minZ,16)!=0)throw new IllegalArgumentException("not chunk minimum");var value=byChunk.get(CaveRegistry.chunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return value==null?List.of():List.copyOf(value);}
    public boolean touches(int minX,int minZ){return !nearChunk(minX,minZ).isEmpty();}
    public boolean claims(int x,int y,int z){return code(x,y,z).hollow();}
    public boolean owns(int x,int y,int z){return code(x,y,z)!=Block.KEEP;}
    public boolean route(int x,int y,int z){var cell=new Cell(x,y,z);for(var body:near(x,z))if(body.route.contains(cell))return true;return false;}
    public Block code(int x,int y,int z){
        Body owner=null;Block interior=Block.KEEP;
        for(var body:near(x,z)){var code=raw(body,x,y,z);if(code.hollow()&&(owner==null||body.id<owner.id)){owner=body;interior=code;}}
        if(owner!=null)return interior;
        for(var body:near(x,z)){Block code=raw(body,x,y,z);if(code!=Block.KEEP&&(owner==null||body.id<owner.id)){owner=body;interior=code;}}
        return interior;
    }
    public int[] hollowSpans(int x,int z){
        var nearby=near(x,z);if(nearby.isEmpty())return CaveRegistry.EMPTY;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var body:nearby){lo=Math.min(lo,body.minY);hi=Math.max(hi,body.maxY);}var out=new int[Math.max(0,(hi-lo+1)*2)];int n=0,start=Integer.MIN_VALUE;
        for(int y=lo;y<=hi;y++){boolean hollow=code(x,y,z).hollow();if(hollow&&start==Integer.MIN_VALUE)start=y;if(!hollow&&start!=Integer.MIN_VALUE){out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;}}
        if(start!=Integer.MIN_VALUE){out[n++]=start;out[n++]=hi;}return n==0?CaveRegistry.EMPTY:Arrays.copyOf(out,n);
    }
    public void forEachShielded(int minX,int minZ,Shield shield){for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(var body:near(x,z))for(int y=body.minY;y<=body.maxY;y++)if(code(x,y,z)!=Block.KEEP)shield.set(x,y,z);}
    public interface Shield{void set(int x,int y,int z);}
    private List<Body> near(int x,int z){var value=byChunk.get(CaveRegistry.chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)));return value==null?List.of():value;}
    private Block raw(Body body,int x,int y,int z){
        if(x<body.minX||x>body.maxX||z<body.minZ||z>body.maxZ||y<body.minY||y>body.maxY)return Block.KEEP;
        var interior=interior(body,x,y,z);if(interior!=Block.KEEP)return interior;
        double dx=x+.5-body.backX,dz=z+.5-body.backZ,along=dx*body.axisX+dz*body.axisZ,across=-dx*body.axisZ+dz*body.axisX;
        double centreY=body.head+1.5,ry=3.8;
        boolean nearRoute=near(body.route,x,y,z)||near(body.ventRoute,x,y,z);
        if(Math.hypot(x+.5-body.mouthX,z+.5-body.mouthZ)<1.5&&y>body.ground)return Block.KEEP;
        boolean waterFace=interior(body,x-1,y,z)==Block.WATER||interior(body,x+1,y,z)==Block.WATER
                ||interior(body,x,y,z-1)==Block.WATER||interior(body,x,y,z+1)==Block.WATER
                ||interior(body,x,y+1,z)==Block.WATER;
        double outer=(body.radius+1)*(body.radius+1);boolean shell=nearRoute||along*along/(outer*1.7)+across*across/outer+(y+.5-centreY)*(y+.5-centreY)/((ry+1)*(ry+1))<=1;
        if(!shell&&!waterFace)return Block.KEEP;return y<body.backY?Block.FLOOR:Block.SHELL;
    }
    private static Block interior(Body body,int x,int y,int z) {
        if(x<body.minX||x>body.maxX||z<body.minZ||z>body.maxZ||y<body.minY||y>body.maxY)return Block.KEEP;
        var cell=new Cell(x,y,z);boolean throat=body.route.contains(cell)||body.ventRoute.contains(cell);
        double dx=x+.5-body.backX,dz=z+.5-body.backZ,along=dx*body.axisX+dz*body.axisZ,across=-dx*body.axisZ+dz*body.axisX;
        double ry=3.8,vertical=y+.5-(body.head+1.5);
        boolean chamber=along*along/(body.radius*body.radius*1.7)+across*across/(body.radius*body.radius)
                +vertical*vertical/(ry*ry)<=1;
        if(!throat&&!chamber)return Block.KEEP;
        return y+.5<=body.head?Block.WATER:Block.AIR;
    }
    private static boolean near(Set<Cell> cells,int x,int y,int z){return cells.contains(new Cell(x-1,y,z))||cells.contains(new Cell(x+1,y,z))||cells.contains(new Cell(x,y-1,z))||cells.contains(new Cell(x,y+1,z))||cells.contains(new Cell(x,y,z-1))||cells.contains(new Cell(x,y,z+1));}
    private static boolean competent(Lithology.Unit unit){return switch(unit){case TUFF,BRECCIA,MUDSTONE,GYPSUM,HALITE->false;default->true;};}
}
