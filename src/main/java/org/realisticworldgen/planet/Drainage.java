package org.realisticworldgen.planet;

import java.util.*;
import java.io.*;

/** Multi-source priority flood: every land node routes to an already settled outlet. */
public final class Drainage {
    final int[] downstream, basin;
    final float[] spill, accumulation, sediment;
    final byte[] order;
    /** BASE LEVEL: the cells of a closed lake, whose water leaves by evaporation and never runs on ({@link ClosedBasins}).
     *  All false until {@link ClosedBasins#close} marks them. */
    final boolean[] closed;
    public boolean closed(int cell) { return closed[cell]; }
    public int downstream(int cell) { return downstream[cell]; }
    public int basin(int cell) { return basin[cell]; }
    public float spill(int cell) { return spill[cell]; }
    public float accumulation(int cell) { return accumulation[cell]; }
    public float sediment(int cell) { return sediment[cell]; }
    public int order(int cell) { return order[cell]; }
    /** Steps to the basin outlet; bounded by the grid so a corrupted graph cannot hang a diagnostic. */
    public int distanceToOutlet(int cell) {
        int steps=0;
        for(int i=cell;downstream[i]>=0&&steps<=downstream.length;i=downstream[i]) steps++;
        return steps;
    }
    /** A divide cell has no upslope contributor: its accumulation is its own local precipitation. */
    public boolean divide(PlanetGrid grid,int cell) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            if(downstream[grid.neighbor(cell,dx,dz)]==cell) return false;
        }
        return true;
    }
    /** Discharge classes track the stream hierarchy for diagnostics and map layers. */
    public String dischargeClass(int cell) {
        float flow=accumulation[cell];
        return flow<=0?"none":flow<5?"seep":flow<20?"brook":flow<80?"stream":flow<400?"river":flow<2000?"major river":"trunk";
    }
    private record Node(int index,float level) {}
    Drainage(DataInput in,int count) throws IOException {
        downstream=new int[count];basin=new int[count];spill=new float[count];
        accumulation=new float[count];sediment=new float[count];order=new byte[count];closed=new boolean[count];
        for(int i=0;i<count;i++) {
            downstream[i]=in.readInt();basin[i]=in.readInt();spill[i]=in.readFloat();
            accumulation[i]=in.readFloat();sediment[i]=in.readFloat();order[i]=in.readByte();
            if(downstream[i]<-1||downstream[i]>=count||basin[i]<0||basin[i]>=count||
                    !Float.isFinite(spill[i])||!Float.isFinite(accumulation[i])||!Float.isFinite(sediment[i])||
                    accumulation[i]<0||sediment[i]<0||order[i]<1)
                throw new IOException("Invalid stored drainage cell "+i);
        }
        for(int i=0;i<count;i++) if(downstream[i]>=0&&spill[downstream[i]]>=spill[i])
            throw new IOException("Stored drainage graph is not downhill at "+i);
    }
    void write(DataOutput out) throws IOException {
        for(int i=0;i<downstream.length;i++) {
            out.writeInt(downstream[i]);out.writeInt(basin[i]);out.writeFloat(spill[i]);
            out.writeFloat(accumulation[i]);out.writeFloat(sediment[i]);out.writeByte(order[i]);
        }
    }
    /** Every cell at or under the sea is an outlet: the routing DrainageBreaching and Glaciation run on the field before
     *  its hollows are settled. */
    public Drainage(PlanetGrid grid,float[] height,float[] precipitation,int seaLevel) {this(grid,height,precipitation,seaLevel,false);}
    /** @param openSea BASE LEVEL: only the OPEN sea is an outlet ({@link #openSea}), and ground under the waterline that the
     *  open sea does not reach is a closed basin like any other hollow -- the flood fills it to its rim, so it holds a lake at
     *  its own spill level. Every cell at or under the sea used to be one: an inland hollow cut under the waterline, a rift
     *  graben or a crater, was taken for the sea, its rivers ended at it as at a coast, and the sampler flooded it to the
     *  sea's level -- 1,307 cells in eleven bodies on MEDIUM at seed 847, 23 million columns of sea water up to 38 cells
     *  inland. The planet's hydrology passes true; the pre-routing passes keep every cell under the sea as an outlet. */
    public Drainage(PlanetGrid grid,float[] height,float[] precipitation,int seaLevel,boolean openSea) {
        int count=height.length;
        downstream=new int[count];basin=new int[count];spill=new float[count];
        accumulation=new float[count];sediment=new float[count];order=new byte[count];closed=new boolean[count];
        Arrays.fill(downstream,-1);Arrays.fill(basin,-1);
        boolean[] seen=new boolean[count];int[] visited=new int[count];int size=0;
        var queue=new PriorityQueue<Node>(Comparator.comparingDouble(Node::level).thenComparingInt(Node::index));
        boolean[] outlet=openSea?openSea(grid,height,seaLevel):null;
        for(int i=0;i<count;i++) if(openSea?outlet[i]:height[i]<=seaLevel) {
            seen[i]=true;spill[i]=seaLevel;basin[i]=i;queue.add(new Node(i,seaLevel));
        }
        if(queue.isEmpty()) throw new IllegalArgumentException("Drainage needs a receiving ocean");
        while(!queue.isEmpty()) {
            Node node=queue.remove();int i=node.index;visited[size++]=i;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int j=grid.neighbor(i,dx,dz);
                if(seen[j]) continue;
                seen[j]=true;downstream[j]=i;basin[j]=basin[i];
                spill[j]=Math.max(height[j],spill[i]+.001f);
                queue.add(new Node(j,spill[j]));
            }
        }
        if(size!=count) throw new IllegalStateException("Disconnected planet grid");
        accumulate(visited,height,precipitation,seaLevel);
    }
    /** Discharge, sediment and stream order, summed from the tops down the flow tree in {@code visited} order reversed (the
     *  flood's order, outlets first). A cell adds its own rain unless it is an outlet; a closed lake's cells pass nothing on
     *  out of the lake. */
    void accumulate(int[] visited,float[] height,float[] precipitation,int seaLevel) {
        int count=downstream.length;
        byte[] maximumIncoming=new byte[count],sameOrder=new byte[count];
        for(int i=0;i<count;i++) {
            // An outlet is the sea; every other cell is land or a lake, whatever its height (BASE LEVEL). The same as the old
            // test, height over the sea, wherever every cell under the sea is an outlet.
            boolean land=downstream[i]>=0;
            accumulation[i]=land ? Math.max(.05f,precipitation[i]) : 0;
            sediment[i]=land ? accumulation[i]*(.15f+Math.max(0,height[i]-seaLevel)*.01f) : 0;
        }
        for(int k=count-1;k>=0;k--) {
            int i=visited[k];
            order[i]=(byte)Math.max(1,maximumIncoming[i]+(sameOrder[i]>1 ? 1 : 0));
            int to=downstream[i];
            if(to>=0&&!(closed[i]&&!closed[to])) {
                accumulation[to]+=accumulation[i];
                sediment[to]+=sediment[i];
                if(order[i]>maximumIncoming[to]) { maximumIncoming[to]=order[i];sameOrder[to]=1; }
                else if(order[i]==maximumIncoming[to]) sameOrder[to]++;
            }
        }
    }
    /** The cells in the order the priority flood settles them: by spill, then index (Node's order). What {@link #accumulate}
     *  walks, recovered from the graph alone so a restored planet walks it too. */
    int[] floodOrder() {
        int count=downstream.length;long[] keys=new long[count];
        // Every spill is at or over the sea's level, so positive, and a positive float's bits order as the float does.
        for(int i=0;i<count;i++) keys[i]=((long)Float.floatToIntBits(spill[i])<<32)|i;
        Arrays.sort(keys);
        int[] order=new int[count];for(int k=0;k<count;k++) order[k]=(int)keys[k];
        return order;
    }
    /** BASE LEVEL. The open sea: the cells at or under the waterline joined (through their eight neighbours) to the largest
     *  body of them, or to any body at least {@link #OPEN_SEA_SHARE} of its size -- an ocean on its own. Anything smaller and
     *  apart is ground under the waterline inland, which the sea does not reach. */
    static boolean[] openSea(PlanetGrid grid,float[] height,int seaLevel) {
        int count=height.length;int[] body=new int[count];Arrays.fill(body,-1);int[] queue=new int[count];
        var sizes=new ArrayList<Integer>();
        for(int i=0;i<count;i++) {
            if(body[i]>=0||height[i]>seaLevel) continue;
            int id=sizes.size(),head=0,tail=0;queue[tail++]=i;body[i]=id;
            while(head<tail) {
                int c=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int n=grid.neighbor(c,dx,dz);
                    if(body[n]<0&&height[n]<=seaLevel) {body[n]=id;queue[tail++]=n;}
                }
            }
            sizes.add(tail);
        }
        int largest=0;for(int size:sizes) largest=Math.max(largest,size);
        boolean[] open=new boolean[count];
        for(int i=0;i<count;i++) open[i]=body[i]>=0&&sizes.get(body[i])>=OPEN_SEA_SHARE*largest;
        return open;
    }
    /** How large a body under the waterline must be, against the largest, to be an ocean of its own rather than an inland
     *  hollow: a twentieth. The inland bodies measured run to 712 cells against an ocean of 183,629 on MEDIUM. */
    static final double OPEN_SEA_SHARE=.05;
}
