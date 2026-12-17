package org.realisticworldgen.planet;

import java.util.*;

public record PlanetStatistics(double landFraction,int continents,int oceanBasins,double largestOceanFraction,
                               List<Integer> landAreas,List<Integer> oceanAreas,double minHeight,double maxHeight,
                               int riverCells,int lakeCells,int maxStreamOrder,double totalDischarge) {
    /** Reporting threshold: a substantial landmass contains at least 2% of this world's land. Anything smaller is
     *  an island, which is the same line drawn from the other side. */
    private static final double SUBSTANTIAL=.02;
    static boolean island(int cells,int totalLand) {return cells<totalLand*SUBSTANTIAL;}
    public long substantialLandmasses() {
        int land=landAreas.stream().mapToInt(Integer::intValue).sum();
        return landAreas.stream().filter(area->area>=land*SUBSTANTIAL).count();
    }
    public double largestLandShare() {return (double)landAreas.getFirst()/landAreas.stream().mapToInt(Integer::intValue).sum();}
    public static PlanetStatistics measure(PlanetModel model) {
        int size=model.grid.count;boolean[] seen=new boolean[size];int[] queue=new int[size];
        var land=new ArrayList<Integer>();var ocean=new ArrayList<Integer>();
        final int[] dx={1,-1,0,0},dz={0,0,1,-1};
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY,total=0;int rivers=0,lakes=0,order=0;
        for(int i=0;i<size;i++) {
            double h=model.height(i);min=Math.min(min,h);max=Math.max(max,h);
            if(h>model.config.seaLevel()&&model.drainage.accumulation[i]>=5) rivers++;
            if(h>model.config.seaLevel()&&model.drainage.spill[i]-h>2) lakes++;
            order=Math.max(order,model.drainage.order[i]);
            if(model.drainage.downstream[i]<0) total+=model.drainage.accumulation[i];
            if(seen[i]) continue;
            boolean isLand=h>model.config.seaLevel();int head=0,tail=0;seen[i]=true;queue[tail++]=i;
            while(head<tail) {
                int current=queue[head++];
                for(int d=0;d<4;d++) {
                    int j=model.grid.neighbor(current,dx[d],dz[d]);
                    if(!seen[j]&&(model.height(j)>model.config.seaLevel())==isLand) {seen[j]=true;queue[tail++]=j;}
                }
            }
            (isLand?land:ocean).add(tail);
        }
        land.sort(Comparator.reverseOrder());ocean.sort(Comparator.reverseOrder());
        return new PlanetStatistics(model.landFraction(),land.size(),ocean.size(),(double)ocean.getFirst()/size,
                List.copyOf(land),List.copyOf(ocean),min,max,rivers,lakes,order,total);
    }
    /** Where an island came from: a hotspot plume under it, a subduction arc, a spreading ridge, a stranded piece
     *  of continent, or a high on ordinary oceanic crust. */
    public enum Provenance {HOTSPOT,ARC,RIDGE,CONTINENTAL,OCEANIC}
    public record Island(int cell,int cells,double areaKm2,double peak,Geology.Province province,double purity,
                         Provenance provenance,double sandyShore,double cliffShore,boolean lake,boolean craterLake,int archipelago) {}
    /** A cluster of islands whose gaps are all shorter than the clustering distance, with the rock province and
     *  provenance most of its ground shares and the share that does. */
    public record Archipelago(int id,int islands,Geology.Province province,double purity,Provenance provenance,double provenanceShare) {}
    public record IslandCensus(List<Island> islands,List<Archipelago> archipelagos,double gapMetres) {
        public long count(java.util.function.Predicate<Island> test) {return islands.stream().filter(test).count();}
    }
    /** Every island on the coarse grid, classified, and grouped into archipelagos.
     *
     *  A measurement, not a generator: it reads the tectonic, geologic and hydrologic fields that built each
     *  island and changes nothing. Islands the sampler alone raises — barrier islands, atoll islets — are not
     *  on the coarse grid and are counted from {@link ShoreForms} instead. An island is an 8-connected land
     *  component below the substantial-landmass share; archipelagos join islands closer than 6 km (in cells,
     *  bounded so a coarse planet still has a gap of two cells and a fine one does not search forever). */
    public static IslandCensus islands(PlanetModel model) {
        var grid=model.grid;int count=grid.count,sea=model.config.seaLevel();double cellWidth=model.config.cellWidth();
        int[] component=new int[count],queue=new int[count];Arrays.fill(component,-1);
        var members=new ArrayList<int[]>();int totalLand=0;
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea||component[i]>=0) continue;
            int id=members.size(),head=0,tail=0;component[i]=id;queue[tail++]=i;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(model.height(to)>sea&&component[to]<0) {component[to]=id;queue[tail++]=to;}
                }
            }
            members.add(Arrays.copyOf(queue,tail));totalLand+=tail;
        }
        var islands=new ArrayList<Island>();var cellsOf=new ArrayList<int[]>();
        boolean[] crater=new boolean[count];
        // A summit crater cut for a lake counts, as does an impact crater that happens to hold one.
        for(int site:model.coastalCarve.craterLakes()) {
            int reach=(int)Math.max(1,Math.round(320/cellWidth))+1;
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) crater[grid.neighbor(site,dx,dz)]=true;
        }
        for(var c:model.craters) {
            int reach=(int)Math.ceil(c.radiusCells());
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
                if(dx*dx+dz*dz<=c.radiusCells()*c.radiusCells()) crater[grid.neighbor(c.cell(),dx,dz)]=true;
        }
        int convergent=PlateSystem.Boundary.CONVERGENT.ordinal(),divergent=PlateSystem.Boundary.DIVERGENT.ordinal();
        for(int[] cells:members) {
            if(!island(cells.length,totalLand)) continue;
            int[] provinces=new int[Geology.Province.values().length];
            double peak=-1e9,continental=0;int peakCell=cells[0],arc=0,ridge=0,shore=0,sandy=0,cliff=0;boolean lake=false,craterLake=false;
            for(int cell:cells) {
                provinces[model.geology.province(cell).ordinal()]++;
                double h=model.height(cell)-sea;if(h>peak) {peak=h;peakCell=cell;}
                continental+=model.continental(cell);
                if(model.boundary(cell)==convergent) arc++;
                if(model.boundary(cell)==divergent) ridge++;
                if(model.lakes.lake(cell)>=0) {lake=true;if(crater[cell]) craterLake=true;}
                if(model.coasts.kind(cell)!=Coasts.Kind.NONE) {
                    shore++;var kind=Sediment.values()[model.sediment(cell)];
                    if(kind==Sediment.SAND||kind==Sediment.CARBONATE) sandy++;
                    if(model.coasts.kind(cell)==Coasts.Kind.CLIFF) cliff++;
                }
            }
            double plume=model.tectonics.hotspotRise(grid.face(peakCell),grid.u(peakCell),grid.v(peakCell));
            int dominant=0;for(int p=1;p<provinces.length;p++) if(provinces[p]>provinces[dominant]) dominant=p;
            double crust=continental/cells.length;
            Provenance provenance=plume>=50?Provenance.HOTSPOT:arc*2>cells.length&&crust<.5?Provenance.ARC
                    :ridge*2>cells.length&&crust<.42?Provenance.RIDGE:crust>=.42?Provenance.CONTINENTAL:Provenance.OCEANIC;
            cellsOf.add(cells);
            islands.add(new Island(peakCell,cells.length,cells.length*cellWidth*cellWidth/1e6,peak,Geology.Province.values()[dominant],
                    (double)provinces[dominant]/cells.length,provenance,shore==0?0:(double)sandy/shore,shore==0?0:(double)cliff/shore,lake,craterLake,-1));
        }
        // Archipelagos: grow every island outward over water together, and join two islands when their fronts
        // meet within the gap. Breadth-first, so each water cell is claimed by its nearest island.
        int gap=(int)Noise.clamp(Math.round(6000/cellWidth),2,24);
        int[] owner=new int[count],distance=new int[count];Arrays.fill(owner,-1);
        int[] parent=new int[islands.size()];for(int k=0;k<parent.length;k++) parent[k]=k;
        int head=0,tail=0;
        for(int k=0;k<islands.size();k++) for(int cell:cellsOf.get(k)) {owner[cell]=k;queue[tail++]=cell;}
        while(head<tail) {
            int at=queue[head++];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(at,dx,dz);
                if(owner[to]<0) {
                    if(model.height(to)>sea||distance[at]*2+1>gap) continue;
                    owner[to]=owner[at];distance[to]=distance[at]+1;queue[tail++]=to;
                } else if(owner[to]!=owner[at]&&distance[at]+distance[to]+1<=gap) union(parent,owner[at],owner[to]);
            }
        }
        var groups=new java.util.TreeMap<Integer,List<Integer>>();
        for(int k=0;k<islands.size();k++) groups.computeIfAbsent(find(parent,k),x->new ArrayList<>()).add(k);
        var archipelagos=new ArrayList<Archipelago>();
        for(var group:groups.values()) {
            if(group.size()<3) continue;
            int id=archipelagos.size();
            int[] provinces=new int[Geology.Province.values().length],origins=new int[Provenance.values().length];int ground=0;
            for(int k:group) {
                var island=islands.get(k);
                for(int cell:cellsOf.get(k)) provinces[model.geology.province(cell).ordinal()]++;
                origins[island.provenance().ordinal()]+=island.cells();ground+=island.cells();
                islands.set(k,new Island(island.cell(),island.cells(),island.areaKm2(),island.peak(),island.province(),island.purity(),
                        island.provenance(),island.sandyShore(),island.cliffShore(),island.lake(),island.craterLake(),id));
            }
            int p=0,o=0;
            for(int k=1;k<provinces.length;k++) if(provinces[k]>provinces[p]) p=k;
            for(int k=1;k<origins.length;k++) if(origins[k]>origins[o]) o=k;
            archipelagos.add(new Archipelago(id,group.size(),Geology.Province.values()[p],(double)provinces[p]/ground,
                    Provenance.values()[o],(double)origins[o]/ground));
        }
        return new IslandCensus(List.copyOf(islands),List.copyOf(archipelagos),gap*cellWidth);
    }
    private static int find(int[] parent,int k) {while(parent[k]!=k) {parent[k]=parent[parent[k]];k=parent[k];}return k;}
    private static void union(int[] parent,int a,int b) {a=find(parent,a);b=find(parent,b);if(a!=b) parent[Math.max(a,b)]=Math.min(a,b);}
}
