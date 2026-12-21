package org.realisticworldgen.planet;

import java.io.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PlanetConfig.Topology;

/** Tiny drainage fixtures, no planet construction. */
class PlacerTransportTests {
    static PlanetGrid grid(Topology topology,int n) {
        return new PlanetGrid(new PlanetConfig(4096,n,8,.7,1,.45,63,topology,true));
    }
    static Drainage blank(PlanetGrid grid) throws IOException {
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        for(int i=0;i<grid.count;i++) {
            out.writeInt(-1);out.writeInt(0);out.writeFloat(0);
            out.writeFloat(1);out.writeFloat(0);out.writeByte(1);
        }
        return new Drainage(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),grid.count);
    }
    static PlacerTransport channel(PlanetGrid grid,Drainage d,int source) {
        return new PlacerTransport(grid,d,c->true,(ore,c)->c==source?255:0);
    }

    @Test void everyFamilyHasAnExclusiveEndAndNoRoundingTail() throws IOException {
        var g=grid(Topology.BOUNDED,128);
        var d=blank(g);
        for(int i=0;i<110;i++) d.downstream[i]=i+1;
        var calls=new AtomicInteger();
        var t=new PlacerTransport(g,d,c->true,(ore,c)->{
            assertNotEquals(Ore.GARNET,ore);
            calls.incrementAndGet();
            return c==1?255:0;
        });
        for(var ore:Ore.values()) {
            int n=switch(ore) {
                case GOLD,DIAMOND,SILVER -> 48;
                case TIN,PLATINUM,RUBY,SAPPHIRE -> 24;
                case GARNET -> 96;
                default -> 0;
            };
            int before=calls.get();
            assertEquals(0,t.strength(ore,0),ore.name());
            for(int k=0;k<=n;k++) {
                double expected=k==n?0:Math.round(255*Math.exp(-k*48.0/(18*n)))/255.0;
                assertEquals(expected,t.strength(ore,1+k),ore+" at "+k);
                assertEquals(k==n?0:k,t.reach(ore,1+k));
            }
            if(n==0) assertEquals(before,calls.get());
        }
        assertTrue(t.strength(Ore.GARNET,57)>0);
        assertEquals(0,t.strength(Ore.DIAMOND,57));
    }

    @Test void noUpstreamOreNoSignalEvenBesideAProductiveStream() throws IOException {
        var g=grid(Topology.BOUNDED,32);
        var d=blank(g);
        d.downstream[0]=1;d.downstream[1]=2;d.downstream[2]=3;
        d.downstream[32]=33;d.downstream[33]=2;d.downstream[34]=35;
        for(int source:new int[]{-1,3,34}) {
            var t=channel(g,d,source);
            assertEquals(0,t.strength(Ore.GOLD,2));
            assertEquals(0,t.reach(Ore.GOLD,2));
            assertEquals(0,t.junction(2,c->true));
        }
        var supplied=channel(g,d,32);
        assertEquals(0,supplied.strength(Ore.GOLD,1));
        assertEquals(2,supplied.reach(Ore.GOLD,2));
        assertEquals(3,supplied.reach(Ore.GOLD,3));
        var sea=new PlacerTransport(g,d,c->c!=33,(ore,c)->c==32?255:0);
        assertEquals(0,sea.strength(Ore.GOLD,3));
        d.closed[33]=true;
        var lake=channel(g,d,32);
        assertEquals(0,lake.strength(Ore.GOLD,33));
        assertEquals(0,lake.strength(Ore.GOLD,3));
        assertEquals(0,lake.junction(2,c->true));
    }

    @Test void nearerOfEqualBytesWinsAndADeeperAlternativeSurvivesTheCutoff() throws IOException {
        var g=grid(Topology.BOUNDED,64);
        var d=blank(g);
        for(int i=0;i<55;i++) d.downstream[i]=i+1;
        d.downstream[66]=2;
        var tied=new PlacerTransport(g,d,c->true,(ore,c)->c==0?255:c==66?241:0);
        assertEquals(228/255.0,tied.strength(Ore.GOLD,2));
        assertEquals(1,tied.reach(Ore.GOLD,2));
        var t=new PlacerTransport(g,d,c->true,(ore,c)->c==0?255:c==2?100:0);
        assertEquals(47,t.reach(Ore.GOLD,47));
        assertEquals(46,t.reach(Ore.GOLD,48));
        assertEquals(0,t.strength(Ore.GOLD,50));
    }

    @Test void junctionNeedsAQualifyingProductiveTributaryAndFadesTwice() throws IOException {
        var g=grid(Topology.BOUNDED,32);
        var d=blank(g);
        d.downstream[0]=1;d.downstream[32]=1;
        d.downstream[1]=2;d.downstream[2]=3;d.downstream[3]=4;
        d.accumulation[0]=100;d.accumulation[32]=20;
        assertEquals(0,channel(g,d,0).junction(1,c->true));
        var t=channel(g,d,32);
        assertEquals(1,t.junction(1,c->true));
        assertEquals(.6,t.junction(2,c->true));
        assertEquals(.3,t.junction(3,c->true));
        assertEquals(0,t.junction(4,c->true));
        assertEquals(0,t.junction(1,c->c!=32));
        d.accumulation[32]=19;
        assertEquals(0,t.junction(1,c->true));
        d.accumulation[32]=100;
        assertEquals(1,t.junction(1,c->true));
        var both=new PlacerTransport(g,d,c->true,(ore,c)->c==0?255:c==32?100:0);
        assertEquals(100/255.0,both.junction(1,c->true));
    }

    @Test void edgesAndCornersCountOnePhysicalInflowOnce() throws IOException {
        for(var topology:Topology.values()) {
            var g=grid(topology,32);
            var d=blank(g);
            for(int f=0;f<g.config.faces();f++) {
                int at=g.index(f,0,0);
                int up=g.neighbor(at,-1,-1);
                if(topology==Topology.BOUNDED) up=1;
                d.downstream[up]=at;
                var t=channel(g,d,up);
                int count=0;
                for(int i=0;i<8;i++) if(t.incoming(at,i)==up) count++;
                assertEquals(1,count,topology.name());
                assertEquals(1,t.reach(Ore.GOLD,at));
                assertEquals(0,t.junction(at,c->true));
                d.downstream[up]=-1;
            }
        }
    }

    @Test void readOnlyQueriesStayLocalAndColdReadersAgree() throws Exception {
        var g=grid(Topology.BOUNDED,64);
        var d=blank(g);
        for(int i=0;i<63;i++) d.downstream[i]=i+1;
        var calls=new AtomicInteger();
        var t=new PlacerTransport(g,d,c->true,(ore,c)->{
            assertTrue(c>=16&&c<=63);
            calls.incrementAndGet();
            return c==16?255:0;
        });
        assertEquals(0,calls.get());
        assertEquals(47,t.reach(Ore.GOLD,63));
        assertEquals(48,calls.get());
        for(int i=0;i<250;i++) assertTrue(t.strength(Ore.GOLD,63)>0);
        assertEquals(48,calls.get());
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->t.strength(Ore.DIAMOND,63));
            var second=pool.submit(()->t.reach(Ore.DIAMOND,63));
            assertEquals(t.strength(Ore.GOLD,63),first.get());
            assertEquals(47,second.get());
            assertEquals(47,t.reach(Ore.DIAMOND,63));
        }
    }

    @Test void independentForwardWashAgreesAfterDrainageReloadInEitherQueryOrder() throws IOException {
        var g=grid(Topology.WRAPPED,32);
        var d=blank(g);
        int[] grades=new int[g.count];
        for(int i=0;i<g.count;i++) {
            d.spill[i]=g.z(i);
            if(g.z(i)>0) d.downstream[i]=g.neighbor(i,i%3-1,-1);
            if(i%19==0) grades[i]=90+i%166;
        }
        var bytes=new ByteArrayOutputStream();
        d.write(new DataOutputStream(bytes));
        var loaded=new Drainage(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),g.count);
        for(var ore:new Ore[]{Ore.GOLD,Ore.TIN,Ore.GARNET}) {
            int end=ore==Ore.GOLD?48:ore==Ore.TIN?24:96;
            int[] power=new int[g.count],distance=new int[g.count];
            for(int from=0;from<g.count;from++) if(grades[from]>0) {
                int at=from;
                for(int k=0;k<end&&at>=0;k++,at=d.downstream(at)) {
                    int q=(int)Math.round(grades[from]*Math.exp(-k*48.0/(18*end)));
                    if(q>power[at]||q==power[at]&&k<distance[at]) {
                        power[at]=q;
                        distance[at]=k;
                    }
                }
            }
            for(var graph:new Drainage[]{d,loaded}) {
                var t=new PlacerTransport(g,graph,c->true,(o,c)->grades[c]);
                for(int j=0;j<g.count;j++) {
                    int i=graph==d?j:g.count-1-j;
                    assertEquals(power[i]/255.0,t.strength(ore,i));
                    assertEquals(distance[i],t.reach(ore,i));
                }
            }
        }
    }
}
