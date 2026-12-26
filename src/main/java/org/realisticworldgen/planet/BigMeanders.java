package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.MeanderGrowthLaw;
import org.realisticworldgen.planet.riverform.MeanderGrowthOptions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Alluvial rivers evolved in world coordinates, including bends that turn back upstream.
 * The descent-path station stays monotone while the geometry migrates: a reach keeps its
 * discharge owner and hydraulic profile, and every consumer uses the same point/project pair.
 * Runs end at major junctions and hydraulic boundaries. Minor final tributary reaches are
 * reserved and published with the mainstem as one transaction. Floor tables are PRE-migration;
 * neither construction nor a cache miss samples the finished terrain.
 * All standard presets are supported. Custom cells coarser than 1024 metres retain legacy geometry:
 * their dense hydraulic grade knots would otherwise defeat the bounded per-column projection cost.
 */
final class BigMeanders {
    static final int MAX_REACHES=24, MAX_SEED_NODES=192, MAX_NODES=384,MAX_ATTACHMENTS=8;
    static final double MAX_SHIFT=240, MAX_SLOPE=.004;
    static boolean supportsCellWidth(double cellWidth) {return cellWidth>0&&cellWidth<=1024;}
    private static final Curve NONE=new Curve(new double[]{0,1},new double[]{0,1},new double[]{0,0},
            new double[]{1,1},new double[]{0,0});
    private final RiverNetwork rivers;
    private final SmallMeanders.Bank bank;
    private final SmallMeanders.Floors floors;
    private final double cellWidth;
    private final int[] segmentOf,localOf;
    private final Segment[] segments;
    private final AtomicReferenceArray<Bundle> built;
    private final Object[] locks;
    private final byte[] scanRadius;
    private int maxScan=3;
    final java.util.concurrent.atomic.AtomicInteger accepted=new java.util.concurrent.atomic.AtomicInteger(),
            overBudget=new java.util.concurrent.atomic.AtomicInteger(),invalidGeometry=new java.util.concurrent.atomic.AtomicInteger(),
            otherChannel=new java.util.concurrent.atomic.AtomicInteger(),outsideStamp=new java.util.concurrent.atomic.AtomicInteger(),
            attachmentFailure=new java.util.concurrent.atomic.AtomicInteger(),attached=new java.util.concurrent.atomic.AtomicInteger(),
            rounded=new java.util.concurrent.atomic.AtomicInteger(),roundingRejected=new java.util.concurrent.atomic.AtomicInteger(),
            roundingUnavailable=new java.util.concurrent.atomic.AtomicInteger();

    private record Attachment(int slot,int join) {}
    private record Segment(int[] slots,Attachment[] attachments,double shift,double maxWidth) {}
    private record Bundle(Curve[] curves) {}
    private enum Rejection {NONE,FLOOR,DOMAIN,STAMP,ATTACHMENT}
    private record Attempt(Bundle bundle,MeanderGrowthLaw.Result result,WidthFit fitted,Validation checked,Rejection rejection) {}
    /** Optional report seam; no histories or per-run statistics are retained by production caches. */
    record Diagnostic(int firstCell,int reaches,double lengthWidths,double widthMin,double widthMax,
                      double roomMin,double roomMean,double roomMax,double targetMean,double targetMax,
                      int seedNodes,int nodes,int steps,boolean converged,int cutoffs,
                      double descentP,double seedP,double finalP,double migrationMetres,double widthReduction,Validation validation) {}
    record Validation(String reason,int edge,int other,double x,double z,double value,double limit) {}
    record AttachmentDiagnostic(int cell,String reason,double value,double limit) {}
    record DomainDiagnostic(int firstCell,int subjectCell,int obstacleCell,String reason,double x,double z,double distance,double required) {}
    private static final Validation VALID=new Validation("valid",-1,-1,0,0,0,0);
    static volatile java.util.function.Consumer<Diagnostic> probe;
    static volatile java.util.function.Consumer<AttachmentDiagnostic> attachmentProbe;
    static volatile java.util.function.Consumer<DomainDiagnostic> domainProbe;
    /** Accepted mainstem history only. Callbacks run during lazy construction: collect the
     *  detached data only, never request a model sample or another lazy curve here. */
    record HistoryDiagnostic(int firstCell,int[] cells,int[] attachmentCells,double cellWidth,double shift,double envelopeCap,
                             double[] baseX,double[] baseZ,double[] baseStation,double[] nominalWidth,
                             java.util.List<MeanderGrowthLaw.ObservedSnapshot> snapshots,
                             MeanderGrowthLaw.ObservedSnapshot accepted,double[] acceptedWidth,
                             java.util.function.DoubleBinaryOperator corridorMargin) {}
    static volatile java.util.function.Consumer<HistoryDiagnostic> historyProbe;

    BigMeanders(RiverNetwork rivers,SmallMeanders.Bank bank,SmallMeanders.Floors floors) {
        this.rivers=rivers;this.bank=bank;this.floors=floors;cellWidth=rivers.smCellWidth();
        segmentOf=new int[rivers.smSlots()];Arrays.fill(segmentOf,-1);
        localOf=new int[segmentOf.length];Arrays.fill(localOf,-1);
        boolean[] eligible=new boolean[segmentOf.length],reserved=new boolean[segmentOf.length];
        int[] first=new int[segmentOf.length],nextIncoming=new int[segmentOf.length];Arrays.fill(first,-1);
        for(int slot=0;slot<segmentOf.length;slot++) {
            eligible[slot]=eligible(slot);int next=rivers.smDownstreamSlot(slot);
            if(next>=0){nextIncoming[slot]=first[next];first[next]=slot;}
        }
        int[][] minorAt=new int[segmentOf.length][];
        for(int slot=0;slot<segmentOf.length;slot++) {
            int next=rivers.smStemNext(slot);
            if(next<0||!eligible[slot]||!eligible[next]||rivers.smFeeders(rivers.smCell(next))<2)continue;
            var side=new ArrayList<Integer>();boolean allowed=true;
            for(int in=first[next];in>=0;in=nextIncoming[in])if(in!=slot) {
                side.add(in);allowed&=attachmentEligible(in);
            }
            double[] flows=side.stream().mapToDouble(rivers::smAccumulation).toArray();
            if(!allowed||side.isEmpty()||side.size()>MAX_ATTACHMENTS||!minorFlows(rivers.smAccumulation(slot),flows))continue;
            minorAt[slot]=side.stream().mapToInt(Integer::intValue).sorted().toArray();
            for(int in:minorAt[slot])reserved[in]=true;
        }
        var all=new ArrayList<Segment>();
        // Walk each stem once. Ineligible reaches are fixed boundaries, never moved to make a run longer.
        for(int head=0;head<segmentOf.length;head++) {
            if(rivers.smStemPrev(head)>=0)continue;
            var run=new ArrayList<Integer>();var joins=new ArrayList<Attachment>();double nodes=0;
            for(int slot=head;slot>=0;slot=rivers.smStemNext(slot)) {
                int from=rivers.smCell(slot);double width=2*rivers.legacyChannelWidth(from,.5,0);
                double cost=2*rivers.smReachMeters(from)/Math.max(1,width);
                if(reserved[slot]||!eligible[slot]||cost>MAX_SEED_NODES) {flush(all,run,joins);nodes=0;continue;}
                int[] incoming=run.isEmpty()?null:minorAt[run.get(run.size()-1)];
                if(run.size()>=MAX_REACHES||nodes+cost>MAX_SEED_NODES||joins.size()+(incoming==null?0:incoming.length)>MAX_ATTACHMENTS) {
                    flush(all,run,joins);nodes=0;incoming=null;
                }
                if(incoming!=null)for(int in:incoming)joins.add(new Attachment(in,run.size()));
                run.add(slot);nodes+=cost;
                int next=rivers.smStemNext(slot);
                if(next<0||rivers.smFeeders(rivers.smCell(next))>1&&minorAt[slot]==null) {flush(all,run,joins);nodes=0;}
            }
            flush(all,run,joins);
        }
        segments=all.toArray(Segment[]::new);built=new AtomicReferenceArray<>(segments.length);locks=new Object[segments.length];
        scanRadius=new byte[rivers.smGrid().count];
        for(int s=0;s<segments.length;s++) {
            locks[s]=new Object();
            int index=0;
            for(int slot:segments[s].slots){segmentOf[slot]=s;localOf[slot]=index++;}
            for(var a:segments[s].attachments){segmentOf[a.slot]=s;localOf[a.slot]=index++;}
            stamp(segments[s]);
        }
    }

    /** Flow ratios use uncapped accumulation: visual width saturation cannot make a creek a major fork. */
    static boolean minorFlows(double main,double[] side) {
        if(!(main>0)||!Double.isFinite(main)||side.length==0)return false;
        double sum=0;for(double q:side){if(!(q>0)||!Double.isFinite(q)||q>.20*main)return false;sum+=q;}
        return sum<=.25*main;
    }

    /** Admission only asks whether the existing wet body fits; migration has its own bank guards. */
    static boolean holdsExistingBody(double width,double left,double right) {
        return width>0&&Double.isFinite(width)&&Double.isFinite(left)&&Double.isFinite(right)
                &&Math.min(left,right)>=.5*width;
    }

    String admission(int slot) {
        int from=rivers.smCell(slot);double margin=Double.POSITIVE_INFINITY;
        for(int k=0;k<=4;k++){double t=k/4.;margin=Math.min(margin,Math.min(floors.f(from,t,0),floors.f(from,t,1))-rivers.legacyChannelWidth(from,t,0));}
        return "eligible="+eligible(slot)+" attachmentEligible="+attachmentEligible(slot)+" owner="+segmentOf[slot]
                +" width="+(2*rivers.legacyChannelWidth(from,.5,0))+" bankRoom="+margin+" slope="+rivers.smSlope(from)
                +" alluvial="+rivers.alluvial(from)+" braid="+rivers.braid(from)+" fall="+rivers.smFall(slot)
                +" fallConstrained="+rivers.smFallConstrained(slot)+" nearFall="+rivers.nearFall(from)+" head="+rivers.headStart(from)+" open="+rivers.openEnd(from)+" estuary="+rivers.smEstuary(from);
    }

    String junctionAdmission(int slot) {
        int next=rivers.smStemNext(slot);if(next<0)return "stem-end";
        var side=new ArrayList<Integer>();
        for(int in=0;in<rivers.smSlots();in++)if(in!=slot&&rivers.smDownstreamSlot(in)==next)side.add(in);
        double main=rivers.smAccumulation(slot),sum=0;var report=new StringBuilder();
        for(int in:side){double flow=rivers.smAccumulation(in);sum+=flow;report.append(" side=").append(rivers.smCell(in)).append(" share=").append(flow/main).append(" [").append(admission(in)).append(']');}
        return "nextEligible="+eligible(next)+" sumShare="+(sum/main)+" minorFlows="+minorFlows(main,side.stream().mapToDouble(rivers::smAccumulation).toArray())+report;
    }

    private boolean attachmentEligible(int slot) {
        int from=rivers.smCell(slot);
        if(rivers.smFallConstrained(slot)||rivers.headStart(from)||rivers.openEnd(from)
                ||rivers.smEstuary(from)>0||rivers.smSlope(from)>SmallMeanders.SLOPE_FLAT||rivers.braid(from)>=.35)return false;
        for(int k=0;k<=4;k++) {
            double t=k/4.,w=2*rivers.legacyChannelWidth(from,t,0);
            double left=floors.f(from,t,0),right=floors.f(from,t,1);
            if(!holdsExistingBody(w,left,right))return false;
        }
        return true;
    }

    private boolean eligible(int slot) {
        int from=rivers.smCell(slot);
        double width=2*rivers.legacyChannelWidth(from,.5,0);
        double smallLimit=cellWidth<=160?SmallMeanders.roundedWidth(cellWidth):12;
        if(width<=smallLimit||rivers.smFallConstrained(slot)||rivers.headStart(from)
                ||rivers.openEnd(from)||rivers.smEstuary(from)>0||rivers.smSlope(from)>MAX_SLOPE
                ||rivers.alluvial(from)<.25||rivers.braid(from)>=.35)return false;
        // Both banks must hold the existing channel; at least one station has migration room.
        double most=0;
        for(int k=0;k<=4;k++) {
            double t=k/4.,w=2*rivers.legacyChannelWidth(from,t,0);
            double left=floors.f(from,t,0),right=floors.f(from,t,1);
            if(!holdsExistingBody(w,left,right))return false;
            most=Math.max(most,(left+right)/Math.max(1,w));
        }
        return most>=3;
    }

    private void flush(List<Segment> all,List<Integer> run,List<Attachment> joins) {
        if(run.isEmpty())return;
        double length=0,width=0,shift=0;
        for(int slot:run) {
            int from=rivers.smCell(slot);length+=rivers.smReachMeters(from);
            for(int k=0;k<=4;k++) {
                width=Math.max(width,2*rivers.legacyChannelWidth(from,k/4.,0));
                shift=Math.max(shift,Math.max(floors.f(from,k/4.,0),floors.f(from,k/4.,1)));
            }
        }
        // A short fragment cannot hold even one mature bend. Leave its complete original geometry alone.
        if(length>=8*width&&run.size()>=2)all.add(new Segment(run.stream().mapToInt(Integer::intValue).toArray(),joins.toArray(Attachment[]::new),
                Math.min(MAX_SHIFT,shift+cellWidth*RiverNetwork.MEANDER_CAP),width*1.6));
        run.clear();joins.clear();
    }

    /** A conservative stamp, known before migration. A validated curve never leaves its host's expanded base box. */
    private void stamp(Segment segment) {
        var grid=rivers.smGrid();
        // The lazy island/sidechannel plan may occupy its entire scan cap even on a narrower main thread.
        double margin=(segment.shift+(RiverNetwork.OUTER+1)*Math.max(cellWidth*RiverNetwork.WIDE_CAP,segment.maxWidth*.5)+2)/cellWidth;
        for(int slot:ownedSlots(segment)) {
            int from=rivers.smCell(slot),hx=grid.x(from),hz=grid.z(from);
            double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=minX,maxZ=maxX;
            for(int j=0;j<=RiverNetwork.STEPS;j++) {double x=rivers.smX(slot,j),z=rivers.smZ(slot,j);minX=Math.min(minX,x);maxX=Math.max(maxX,x);minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);}
            int radius=(int)Math.ceil(Math.max(Math.max(Math.abs(minX-hx),Math.abs(maxX-hx)),Math.max(Math.abs(minZ-hz),Math.abs(maxZ-hz)))+margin+1);
            radius=Math.max(3,radius);maxScan=Math.max(maxScan,radius);
            for(int z=hz-radius;z<=hz+radius;z++)for(int x=hx-radius;x<=hx+radius;x++) {
                int cell=grid.index(0,x,z);scanRadius[cell]=(byte)Math.max(scanRadius[cell]&255,radius);
            }
        }
    }

    boolean candidate(int slot) {return segmentOf[slot]>=0;}
    boolean attachment(int slot) {int s=segmentOf[slot];return s>=0&&localOf[slot]>=segments[s].slots.length;}
    int segmentCount() {return segments.length;}
    int[] segmentSlots(int segment) {return segments[segment].slots.clone();}
    int[] attachmentSlots(int segment) {return Arrays.stream(segments[segment].attachments).mapToInt(Attachment::slot).toArray();}
    int owner(int slot) {return segmentOf[slot];}
    int joinSlot(int slot) {
        int s=segmentOf[slot];if(s<0||!attachment(slot))return -1;
        return segments[s].slots[segments[s].attachments[localOf[slot]-segments[s].slots.length].join];
    }
    private static int[] ownedSlots(Segment segment) {
        int[] slots=Arrays.copyOf(segment.slots,segment.slots.length+segment.attachments.length);
        for(int i=0;i<segment.attachments.length;i++)slots[segment.slots.length+i]=segment.attachments[i].slot;
        return slots;
    }
    String statistics() {return "candidates="+segments.length+" accepted="+accepted+" budget="+overBudget
            +" floor/self="+invalidGeometry+" domain="+otherChannel+" stamp="+outsideStamp+" attachmentRejected="+attachmentFailure+" attached="+attached
            +" rounded="+rounded+" roundingRejected="+roundingRejected+" roundingUnavailable="+roundingUnavailable;}
    int maxScanRadius() {return maxScan;}
    int scanRadius(int cell) {return scanRadius[cell]&255;}

    Curve curve(int slot) {
        int s=segmentOf[slot];if(s<0)return null;
        Bundle bundle=built.get(s);
        if(bundle==null)synchronized(locks[s]) {bundle=built.get(s);if(bundle==null) {bundle=build(segments[s]);built.set(s,bundle);}}
        Curve curve=bundle.curves[localOf[slot]];return curve==NONE?null:curve;
    }

    private Bundle build(Segment segment) {
        var historyObserver=historyProbe;
        java.util.List<MeanderGrowthLaw.ObservedSnapshot> observed=historyObserver==null?null:new ArrayList<>();
        int n=segment.slots.length*RiverNetwork.STEPS+1;
        double[] x=new double[n],z=new double[n],u=new double[n],w=new double[n],target=new double[n],depth=new double[n],supply=new double[n];
        int nf=segment.slots.length*16+1;
        double[] fx=new double[nf],fz=new double[nf],left=new double[nf],right=new double[nf];
        int k=0;
        for(int i=0;i<segment.slots.length;i++) {
            int slot=segment.slots[i],from=rivers.smCell(slot);
            double shiftX=i==0?0:RiverNetwork.unwrap(rivers.smGrid(),rivers.smX(slot,0),x[k-1]/cellWidth)-rivers.smX(slot,0);
            double shiftZ=i==0?0:RiverNetwork.unwrap(rivers.smGrid(),rivers.smZ(slot,0),z[k-1]/cellWidth)-rivers.smZ(slot,0);
            for(int j=i==0?0:1;j<=RiverNetwork.STEPS;j++,k++) {
                double t=j/(double)RiverNetwork.STEPS;
                x[k]=(rivers.smX(slot,j)+shiftX)*cellWidth;z[k]=(rivers.smZ(slot,j)+shiftZ)*cellWidth;
                if(k>0)u[k]=u[k-1]+StrictMath.hypot(x[k]-x[k-1],z[k]-z[k-1]);
                w[k]=2*rivers.legacyChannelWidth(from,t,0);
                int downstream=rivers.smDownstreamSlot(slot);
                double nextDepth=downstream>=0?rivers.depthLimit(rivers.smCell(downstream)):rivers.depthLimit(from);
                depth[k]=Noise.lerp(rivers.depthLimit(from),nextDepth,t);
                supply[k]=bank.sedimentSupply(x[k],z[k]);
                double room=(floors.f(from,t,0)+floors.f(from,t,1))/Math.max(1,w[k]);
                // Bank strength already controls eligibility, measured floor room and migration speed.
                // The mature shape's target follows available room, without applying that resistance twice.
                target[k]=targetSinuosity(room);
            }
        }
        // Floor tables were traced from the legacy line, not the undisplaced descent path. Keep that
        // reference fixed while the live channel migrates; moving the walls with the river defeats confinement.
        for(int i=0;i<segment.slots.length;i++)for(int j=i==0?0:1;j<=16;j++) {
            int at=i*16+j,from=rivers.smCell(segment.slots[i]);double t=j/16.;
            var p=rivers.legacyPoint(from,t);
            fx[at]=RiverNetwork.unwrap(rivers.smGrid(),p.x(),x[i*RiverNetwork.STEPS]/cellWidth)*cellWidth;
            fz[at]=RiverNetwork.unwrap(rivers.smGrid(),p.z(),z[i*RiverNetwork.STEPS]/cellWidth)*cellWidth;
            left[at]=floors.f(from,t,0);right[at]=floors.f(from,t,1);
        }
        Floor corridor=new Floor(fx,fz,left,right,segment.shift,Math.max(32,cellWidth*.5));
        Curve[] out=new Curve[segment.slots.length+segment.attachments.length];
        Domain domain=buildDomain(corridor,segment,x,z,rivers.smCell(segment.slots[0]));
        if(domain==null){otherChannel.incrementAndGet();return fallback(out);}
        var field=new MeanderGrowthLaw.Bank() {
            public double hardness(double px,double pz){return bank.hardness(px,pz);}
            public double deposit(double px,double pz){return bank.deposit(px,pz);}
            public double moisture(double px,double pz){return bank.moisture(px,pz);}
            public double temperature(double px,double pz){return bank.temperature(px,pz);}
            public double floorMargin(double px,double pz){return domain.margin(px,pz);}
        };
        var station=new MeanderGrowthLaw.Station() {
            public double width(double s){return interpolate(u,w,s);}
            public double hydraulicDepth(double s){return interpolate(u,depth,s);}
            public double supply(double s){return interpolate(u,supply,s);}
            public double maximumWidth(double lo,double hi){return maximum(u,w,lo,hi);}
            public boolean preserveEndWidths(){return true;}
            public double sinuosity(double s){return interpolate(u,target,s);}
            public boolean cutoffAllowed(double lo,double hi) {
                for(var a:segment.attachments){double join=u[a.join*RiverNetwork.STEPS];if(join>lo&&join<hi)return false;}
                return true;
            }
        };
        long seed=rivers.smSeed()^((long)rivers.smCell(segment.slots[0])*0x9e3779b97f4a7c15L)^0x4249475249564552L;
        var result=MeanderGrowthLaw.growBounded(new MeanderGrowthLaw.Segment(x,z,seed),station,field,
                MeanderGrowthOptions.FULL,MAX_NODES,observed==null?null:observed::add);
        if(result==null) {overBudget.incrementAndGet();return fallback(out);}
        double total=u[n-1];
        // Optional refinement is a complete second geometry candidate. Its arrays, width fit and
        // attachments are private to the attempt. A rejected refinement never consumes the original
        // evolved result or turns an otherwise valid migrated bundle into a legacy fallback.
        var shape=RiverCurveResponse.round(result.x(),result.z(),result.station(),result.width(),MAX_NODES);
        Attempt attempt=null;
        if(shape==null)roundingUnavailable.incrementAndGet();
        else if(shape.x().length>result.x().length) {
            byte[] side=new byte[shape.x().length];for(int i=0;i<side.length;i++)side[i]=(byte)Math.signum(shape.curvature()[i]);
            var candidate=new MeanderGrowthLaw.Result(shape.x(),shape.z(),shape.width(),shape.curvature(),side,shape.station(),
                    result.seedX(),result.seedZ(),result.stats(),result.cutoffs(),result.snapshots(),result.steps(),result.capHolds(),result.converged());
            attempt=finish(segment,candidate,corridor,domain,u,w,x,z,false,true);
            if(attempt.bundle==null)roundingRejected.incrementAndGet();else rounded.incrementAndGet();
        }
        if(attempt==null||attempt.bundle==null)attempt=finish(segment,result,corridor,domain,u,w,x,z,true,false);
        result=attempt.result;var fitted=attempt.fitted;var checked=attempt.checked;
        var observer=probe;
        if(observer!=null) {
            double roomMin=Double.POSITIVE_INFINITY,roomMax=0,roomSum=0;
            for(int i=0;i<n;i++){double room=(left[2*i]+right[2*i])/w[i];roomMin=Math.min(roomMin,room);roomMax=Math.max(roomMax,room);roomSum+=room;}
            double moved=0;
            for(int i=0;i<result.x().length;i++) {
                double distance=Double.POSITIVE_INFINITY;
                for(int j=0;j<result.seedX().length-1;j++)distance=Math.min(distance,pointDistance(result.x()[i],result.z()[i],result.seedX()[j],result.seedZ()[j],result.seedX()[j+1],result.seedZ()[j+1]));
                moved=Math.max(moved,distance);
            }
            observer.accept(new Diagnostic(rivers.smCell(segment.slots[0]),segment.slots.length,total/Arrays.stream(w).average().orElse(1),
                    Arrays.stream(w).min().orElse(0),Arrays.stream(w).max().orElse(0),roomMin,roomSum/n,roomMax,
                    Arrays.stream(target).average().orElse(0),Arrays.stream(target).max().orElse(0),result.seedX().length,result.x().length,
                    result.steps(),result.converged(),result.cutoffs().size(),sinuosity(x,z),sinuosity(result.seedX(),result.seedZ()),
                    sinuosity(result.x(),result.z()),moved,fitted.maximumReduction,checked));
        }
        if(attempt.bundle==null) {
            switch(attempt.rejection) {
                case FLOOR -> invalidGeometry.incrementAndGet();
                case DOMAIN -> otherChannel.incrementAndGet();
                case STAMP -> outsideStamp.incrementAndGet();
                case ATTACHMENT -> attachmentFailure.incrementAndGet();
                default -> throw new IllegalStateException("failed bundle without a rejection");
            }
            return fallback(out);
        }
        accepted.incrementAndGet();attached.addAndGet(segment.attachments.length);
        if(historyObserver!=null) {
            int[] mainCells=Arrays.stream(segment.slots).map(rivers::smCell).toArray();
            int[] sideCells=Arrays.stream(segment.attachments).mapToInt(a->rivers.smCell(a.slot)).toArray();
            var finalState=new MeanderGrowthLaw.ObservedSnapshot(result.steps(),result.steps(),result.x().clone(),result.z().clone(),result.station().clone());
            historyObserver.accept(new HistoryDiagnostic(mainCells[0],mainCells,sideCells,cellWidth,segment.shift,
                    Math.max(cellWidth*RiverNetwork.WIDE_CAP,segment.maxWidth*.5),
                    x.clone(),z.clone(),u.clone(),w.clone(),java.util.List.copyOf(observed),finalState,result.width().clone(),domain::margin));
        }
        return attempt.bundle;
    }

    /** No cache publication or acceptance counters occur in a tentative attempt. */
    private Attempt finish(Segment segment,MeanderGrowthLaw.Result result,Floor corridor,Domain domain,
                           double[] u,double[] w,double[] x,double[] z,boolean report,boolean roundedCandidate) {
        Curve[] out=new Curve[segment.slots.length+segment.attachments.length];
        var fitted=fitWidths(result,domain,u,w,true);
        var checked=fitted.validation==VALID?validation(result,domain):fitted.validation;
        if(checked!=VALID) {
            if(report&&domainProbe!=null)ownsBanks(result,domain,true);
            return new Attempt(null,result,fitted,checked,Rejection.FLOOR);
        }
        if(!ownsBanks(result,domain,report))return new Attempt(null,result,fitted,
                new Validation("immutable-domain",-1,-1,result.x()[0],result.z()[0],0,1),Rejection.DOMAIN);
        if(roundedCandidate) {
            double[] curvature=RiverCurveResponse.curvature(result.x(),result.z(),result.width());
            System.arraycopy(curvature,0,result.curvature(),0,curvature.length);
            for(int i=0;i<curvature.length;i++)result.pointBarSide()[i]=(byte)Math.signum(curvature[i]);
        }
        for(int i=0;i<segment.slots.length;i++) {
            int first=i*RiverNetwork.STEPS,last=first+RiverNetwork.STEPS;
            out[i]=slice(result,u,first,last,cellWidth,rivers.gradeSteps());
            if(!gradesFit(rivers.smCell(segment.slots[i]),out[i])) {
                attachmentFailed(segment.slots[i],"main-physical-grade",0,SmallMeanders.SLOPE_FLAT,report);
                return new Attempt(null,result,fitted,new Validation("main-physical-grade",i,-1,
                        out[i].x[0]*cellWidth,out[i].z[0]*cellWidth,0,SmallMeanders.SLOPE_FLAT),Rejection.FLOOR);
            }
            for(int j=0;j<out[i].x.length;j++)out[i].room[j]=Math.max(0,domain.margin(out[i].x[j]*cellWidth,out[i].z[j]*cellWidth));
            // The stamp is an absolute correctness bound, not a suggestion to the migration law.
            if(!within(out[i],x,z,first,last,segment.shift,cellWidth))return new Attempt(null,result,fitted,
                    new Validation("outside-stamp",i,-1,out[i].x[0]*cellWidth,out[i].z[0]*cellWidth,0,segment.shift),Rejection.STAMP);
        }
        for(int i=0;i<segment.attachments.length;i++) {
            var a=segment.attachments[i];Curve main=out[a.join];
            var attachment=buildAttachment(a,main,corridor,segment,x[0],z[0],report);
            if(attachment==null)return new Attempt(null,result,fitted,
                    new Validation("attachment-rejected",i,rivers.smCell(a.slot),main.x[0]*cellWidth,main.z[0]*cellWidth,0,0),Rejection.ATTACHMENT);
            if(!joinsBundle(attachment,out,segment,a,i,report))return new Attempt(null,result,fitted,
                    new Validation("bundle-junction",i,rivers.smCell(a.slot),main.x[0]*cellWidth,main.z[0]*cellWidth,0,0),Rejection.ATTACHMENT);
            out[segment.slots.length+i]=attachment;
        }
        // Publish only after every curve passes. Host-frame normalization is the last local mutation.
        int[] slots=ownedSlots(segment);
        double optionalCap=Math.max(cellWidth*RiverNetwork.WIDE_CAP,segment.maxWidth*.5);
        for(int i=0;i<out.length;i++) {
            out[i].optionalEnvelopeCap=optionalCap;
            out[i].inFrame(rivers.smGrid(),rivers.smX(slots[i],0),rivers.smZ(slots[i],0));
        }
        return new Attempt(new Bundle(out),result,fitted,checked,Rejection.NONE);
    }

    private static Bundle fallback(Curve[] out) {Arrays.fill(out,NONE);return new Bundle(out);}

    private Curve attachmentFailed(int slot,String reason,double value,double limit,boolean report) {
        var observer=attachmentProbe;if(report&&observer!=null)observer.accept(new AttachmentDiagnostic(rivers.smCell(slot),reason,value,limit));
        return null;
    }

    private Curve buildAttachment(Attachment attachment,Curve main,Floor mainFloor,Segment segment,double frameX,double frameZ,boolean report) {
        int slot=attachment.slot,from=rivers.smCell(slot);
        var times=new java.util.TreeSet<Double>();
        for(int j=0;j<=32;j++)times.add(j/32.);
        for(int j=0;j<=rivers.gradeSteps();j++)times.add(j/(double)rivers.gradeSteps());
        double[] t=times.stream().mapToDouble(Double::doubleValue).toArray();int n=t.length;
        double[] x=new double[n],z=new double[n],width=new double[n];
        for(int j=0;j<n;j++) {
            var p=rivers.legacyPoint(from,t[j]);
            x[j]=RiverNetwork.unwrap(rivers.smGrid(),p.x(),frameX/cellWidth);
            z[j]=RiverNetwork.unwrap(rivers.smGrid(),p.z(),frameZ/cellWidth);
            width[j]=2*rivers.legacyChannelWidth(from,t[j],0);
        }
        Curve legacy=new Curve(t,x,z,width,new double[n]);
        Curve candidate=attach(legacy,main.x[0],main.z[0],main.x[1]-main.x[0],main.z[1]-main.z[0]);
        double[] fx=new double[17],fz=new double[17],left=new double[17],right=new double[17];
        for(int j=0;j<=16;j++) {
            var p=rivers.legacyPoint(from,j/16.);
            fx[j]=RiverNetwork.unwrap(rivers.smGrid(),p.x(),frameX/cellWidth)*cellWidth;
            fz[j]=RiverNetwork.unwrap(rivers.smGrid(),p.z(),frameZ/cellWidth)*cellWidth;
            left[j]=floors.f(from,j/16.,0);right[j]=floors.f(from,j/16.,1);
        }
        Floor tributary=new Floor(fx,fz,left,right,segment.shift,Math.max(32,cellWidth*.5));
        double joinRadius=2*Math.max(main.width[0],width[n-1]);
        Corridor corridor=new JoinedFloor(tributary,mainFloor,main.x[0]*cellWidth,main.z[0]*cellWidth,joinRadius);
        double[] baseX=Arrays.stream(x).map(v->v*cellWidth).toArray(),baseZ=Arrays.stream(z).map(v->v*cellWidth).toArray();
        double maxWidth=Arrays.stream(width).max().orElseThrow();
        Domain domain=buildDomain(corridor,new Segment(segment.slots,segment.attachments,segment.shift,maxWidth),baseX,baseZ,from);
        if(domain==null)return attachmentFailed(slot,"attachment-domain-budget",0,0,report);
        var result=worldResult(candidate,cellWidth);
        var fit=fitWidths(result,domain,t,width);
        Validation valid=fit.validation==VALID?validation(result,domain):fit.validation;
        if(valid!=VALID)return attachmentFailed(slot,valid.reason,valid.value,valid.limit,report);
        double[] grades=new double[rivers.gradeSteps()+1];
        for(int j=0;j<grades.length;j++)grades[j]=rivers.legacyPoint(from,j/(double)rivers.gradeSteps()).water();
        if(!gradesFit(legacy,candidate,grades,cellWidth))return attachmentFailed(slot,"attachment-grade",0,SmallMeanders.SLOPE_FLAT,report);
        int mainFrom=rivers.smCell(segment.slots[attachment.join]),mainBefore=rivers.smCell(segment.slots[attachment.join-1]);
        if(Math.abs(grades[grades.length-1]-rivers.legacyPoint(mainFrom,0).water())>1e-5
                ||Math.abs(grades[grades.length-1]-rivers.legacyPoint(mainBefore,1).water())>1e-5)
            return attachmentFailed(slot,"junction-stage",grades[grades.length-1],rivers.legacyPoint(mainFrom,0).water(),report);
        if(!within(candidate,baseX,baseZ,0,n-1,segment.shift,cellWidth))return attachmentFailed(slot,"attachment-stamp",0,segment.shift,report);
        if(!ownsBanks(result,domain,report))
            return attachmentFailed(slot,"attachment-domain",0,0,report);
        for(int j=0;j<n;j++) {
            candidate.width[j]=result.width()[j];
            candidate.bend[j]=Noise.clamp(-result.curvature()[j]*candidate.width[j]*2,-1,1);
            candidate.room[j]=Math.max(0,domain.margin(candidate.x[j]*cellWidth,candidate.z[j]*cellWidth));
        }
        return candidate;
    }

    /** Hermite correction to the existing line. Its upstream two pins and tangent stay fixed;
     * the final derivative follows the receiving mainstem, with the old approach speed. */
    static Curve attach(Curve legacy,double joinX,double joinZ,double tangentX,double tangentZ) {
        int n=legacy.t.length;double[] x=legacy.x.clone(),z=legacy.z.clone();
        double dx=joinX-x[n-1],dz=joinZ-z[n-1],span=legacy.t[n-1]-legacy.t[n-2];
        double vx=(x[n-1]-x[n-2])/span,vz=(z[n-1]-z[n-2])/span;
        double speed=StrictMath.hypot(vx,vz),tl=StrictMath.hypot(tangentX,tangentZ);
        double ex=tl>0?tangentX/tl*speed-vx:0,ez=tl>0?tangentZ/tl*speed-vz:0;
        double held=legacy.t[1],free=1-held;
        for(int i=2;i<n;i++) {
            double s=(legacy.t[i]-held)/free,h=s*s*(3-2*s),g=s*s*(s-1)*free;
            x[i]+=h*dx+g*ex;z[i]+=h*dz+g*ez;
        }
        x[n-1]=joinX;z[n-1]=joinZ;
        return new Curve(legacy.t.clone(),x,z,legacy.width.clone(),legacy.bend.clone());
    }

    static boolean gradesFit(Curve legacy,Curve grown,double[] grades,double cellWidth) {
        for(int j=0;j<grades.length-1;j++) {
            double a=j/(double)(grades.length-1),b=(j+1)/(double)(grades.length-1),drop=grades[j]-grades[j+1];
            double oldLength=curveArc(legacy,a,b)*cellWidth,newLength=curveArc(grown,a,b)*cellWidth;
            if(drop< -1e-6||!(newLength>1e-8)||drop/newLength>Math.max(SmallMeanders.SLOPE_FLAT,1.25*drop/Math.max(1e-8,oldLength))+1e-9)return false;
        }
        return true;
    }

    private boolean gradesFit(int from,Curve candidate) {
        int n=candidate.t.length;double[] x=new double[n],z=new double[n];
        for(int i=0;i<n;i++) {
            var p=rivers.legacyPoint(from,candidate.t[i]);
            x[i]=RiverNetwork.unwrap(rivers.smGrid(),p.x(),candidate.x[0]);z[i]=RiverNetwork.unwrap(rivers.smGrid(),p.z(),candidate.z[0]);
        }
        double[] grades=new double[rivers.gradeSteps()+1];
        for(int j=0;j<grades.length;j++)grades[j]=rivers.legacyPoint(from,j/(double)rivers.gradeSteps()).water();
        return gradesFit(new Curve(candidate.t,x,z,candidate.width,candidate.bend),candidate,grades,cellWidth);
    }

    private static double curveArc(Curve c,double a,double b) {
        double px=c.x(a),pz=c.z(a),length=0;
        for(int i=interval(c.t,a)+1;i<c.t.length&&c.t[i]<b;i++) {
            length+=StrictMath.hypot(c.x[i]-px,c.z[i]-pz);px=c.x[i];pz=c.z[i];
        }
        return length+StrictMath.hypot(c.x(b)-px,c.z(b)-pz);
    }

    private static MeanderGrowthLaw.Result worldResult(Curve c,double cellWidth) {
        int n=c.t.length;double[] x=new double[n],z=new double[n],curvature=new double[n];byte[] side=new byte[n];
        for(int i=0;i<n;i++){x[i]=c.x[i]*cellWidth;z[i]=c.z[i]*cellWidth;}
        for(int i=1;i<n-1;i++) {
            double ax=x[i]-x[i-1],az=z[i]-z[i-1],bx=x[i+1]-x[i],bz=z[i+1]-z[i];
            double turn=StrictMath.atan2(ax*bz-az*bx,ax*bx+az*bz),arc=.5*(StrictMath.hypot(ax,az)+StrictMath.hypot(bx,bz));
            curvature[i]=arc>0?turn/arc:0;side[i]=(byte)Math.signum(curvature[i]);
        }
        return new MeanderGrowthLaw.Result(x,z,c.width.clone(),curvature,side,c.t.clone(),x.clone(),z.clone(),null,List.of(),List.of(),0,0,true);
    }

    private boolean joinsBundle(Curve c,Curve[] bundle,Segment segment,Attachment attachment,int completed,boolean report) {
        double jx=c.x[c.x.length-1],jz=c.z[c.z.length-1];int from=rivers.smCell(attachment.slot);
        double radius=2*Math.max(c.width[c.width.length-1],bundle[attachment.join].width[0])/cellWidth;
        for(int r=0;r<segment.slots.length+completed;r++) {
            Curve other=bundle[r];boolean main=r<segment.slots.length;
            boolean sameJoin=main?(r==attachment.join||r==attachment.join-1):segment.attachments[r-segment.slots.length].join==attachment.join;
            int otherCell=rivers.smCell(main?segment.slots[r]:segment.attachments[r-segment.slots.length].slot);
            for(int a=0;a<c.t.length-1;a++)for(int b=0;b<other.t.length-1;b++) {
                double gap=segmentDistance(c.x[a],c.z[a],c.x[a+1],c.z[a+1],other.x[b],other.z[b],other.x[b+1],other.z[b+1]);
                boolean sharedEnd=a==c.t.length-2&&(StrictMath.hypot(other.x[b]-jx,other.z[b]-jz)<1e-9||StrictMath.hypot(other.x[b+1]-jx,other.z[b+1]-jz)<1e-9);
                if(gap<1e-9&&!sharedEnd){attachmentFailed(attachment.slot,"bundle-crossing",gap,0,report);return false;}
                double wet=.5*(Math.max(c.width[a],c.width[a+1])+Math.max(other.width[b],other.width[b+1]))/cellWidth;
                if(gap>wet)continue;
                double mx=.5*(c.x[a]+c.x[a+1]),mz=.5*(c.z[a]+c.z[a+1]);
                if(!sameJoin||StrictMath.hypot(mx-jx,mz-jz)>radius){attachmentFailed(attachment.slot,"bundle-wet-neck",gap*cellWidth,wet*cellWidth,report);return false;}
                double ex=other.x[b+1]-other.x[b],ez=other.z[b+1]-other.z[b],square=ex*ex+ez*ez;
                double q=square>0?Noise.clamp(((mx-other.x[b])*ex+(mz-other.z[b])*ez)/square,0,1):0;
                double ot=Noise.lerp(other.t[b],other.t[b+1],q),ct=.5*(c.t[a]+c.t[a+1]);
                double otherArc=main&&r==attachment.join?curveArc(other,0,ot):curveArc(other,ot,1);
                if(otherArc>radius||curveArc(c,ct,1)>radius){attachmentFailed(attachment.slot,"junction-arc-overlap",otherArc*cellWidth,radius*cellWidth,report);return false;}
                double delta=Math.abs(rivers.legacyPoint(from,ct).water()-rivers.legacyPoint(otherCell,ot).water());
                if(delta>1){attachmentFailed(attachment.slot,"junction-overlap-stage",delta,1,report);return false;}
            }
        }
        return true;
    }

    /** Two independent cache misses must not migrate into each other's river. Give their wet banks
     * disjoint domains measured against immutable legacy axes; only existing fixed junctions may overlap. */
    private Domain buildDomain(Corridor floor,Segment segment,double[] baseX,double[] baseZ,int subjectCell) {
        var grid=rivers.smGrid();
        double minX=Arrays.stream(baseX).min().orElseThrow(),maxX=Arrays.stream(baseX).max().orElseThrow();
        double minZ=Arrays.stream(baseZ).min().orElseThrow(),maxZ=Arrays.stream(baseZ).max().orElseThrow();
        int pad=(int)Math.ceil((2*segment.shift+segment.maxWidth)/cellWidth)+2;
        int loX=(int)Math.floor(minX/cellWidth)-pad,hiX=(int)Math.ceil(maxX/cellWidth)+pad;
        int loZ=(int)Math.floor(minZ/cellWidth)-pad,hiZ=(int)Math.ceil(maxZ/cellWidth)+pad;
        if((long)(hiX-loX+1)*(hiZ-loZ+1)>16_384)return null;
        var cells=new java.util.TreeSet<Integer>();
        for(int gz=loZ;gz<=hiZ;gz++)for(int gx=loX;gx<=hiX;gx++) {
            int cell=grid.index(0,gx,gz);if(rivers.contains(cell))cells.add(cell);
        }
        for(int slot:ownedSlots(segment))cells.remove(rivers.smCell(slot));
        if(cells.size()>1024)return null;
        // A transaction owns all its immutable reference axes. Merely deleting a reserved
        // tributary from the obstacle set while measuring own distance only to the trunk lets
        // that tributary's upstream predecessor incorrectly claim the moved junction banks.
        // This changes ownership only; the terrain corridor is still tested independently.
        var owned=new ArrayList<OwnedAxis>();
        for(var attachment:segment.attachments) {
            int cell=rivers.smCell(attachment.slot),main=rivers.smCell(segment.slots[attachment.join]);
            double[] px=new double[17],pz=new double[17];
            for(int j=0;j<=16;j++) {
                var p=rivers.legacyPoint(cell,j/16.);
                px[j]=RiverNetwork.unwrap(grid,p.x(),baseX[0]/cellWidth)*cellWidth;
                pz[j]=RiverNetwork.unwrap(grid,p.z(),baseZ[0]/cellWidth)*cellWidth;
            }
            double radius=segment.shift+4*Math.max(rivers.legacyChannelWidth(cell,1,0),rivers.legacyChannelWidth(main,0,0));
            owned.add(new OwnedAxis(px,pz,px[16],pz[16],radius));
        }
        var obstacles=new ArrayList<Obstacle>();
        for(int cell:cells) {
            double[] px=new double[17],pz=new double[17];
            for(int j=0;j<=16;j++) {
                var p=rivers.legacyPoint(cell,j/16.);
                px[j]=RiverNetwork.unwrap(grid,p.x(),baseX[0]/cellWidth)*cellWidth;
                pz[j]=RiverNetwork.unwrap(grid,p.z(),baseZ[0]/cellWidth)*cellWidth;
            }
            boolean start=touches(px,pz,baseX[0],baseZ[0]);
            boolean end=touches(px,pz,baseX[baseX.length-1],baseZ[baseZ.length-1]);
            obstacles.add(new Obstacle(cell,px,pz,start,end));
        }
        return new Domain(floor,owned.toArray(OwnedAxis[]::new),obstacles.toArray(Obstacle[]::new),baseX[0],baseZ[0],
                baseX[baseX.length-1],baseZ[baseZ.length-1],2*segment.maxWidth,rivers.smCell(segment.slots[0]),subjectCell);
    }

    private boolean ownsBanks(MeanderGrowthLaw.Result result,Domain domain,boolean report) {
        for(int i=0;i<result.x().length-1;i++) {
            double dx=result.x()[i+1]-result.x()[i],dz=result.z()[i+1]-result.z()[i],len=StrictMath.hypot(dx,dz);
            int steps=(int)Math.ceil(len/8);
            for(int k=0;k<=steps;k++) {
                double t=k/(double)steps,px=Noise.lerp(result.x()[i],result.x()[i+1],t),pz=Noise.lerp(result.z()[i],result.z()[i+1],t);
                double half=Noise.lerp(result.width()[i],result.width()[i+1],t)*.5;
                for(int side=-1;side<=1;side+=2) {
                    double bx=px-side*dz/len*half,bz=pz+side*dx/len*half;
                    if(!domain.owns(bx,bz)){if(report)domain.report(bx,bz);return false;}
                }
            }
        }
        return true;
    }
    static final class Obstacle {
        final int cell;final double[] x,z;final boolean start,end;
        final double minX,maxX,minZ,maxZ;
        Obstacle(int cell,double[] x,double[] z,boolean start,boolean end) {
            this.cell=cell;this.x=x;this.z=z;this.start=start;this.end=end;
            minX=Arrays.stream(x).min().orElseThrow();maxX=Arrays.stream(x).max().orElseThrow();
            minZ=Arrays.stream(z).min().orElseThrow();maxZ=Arrays.stream(z).max().orElseThrow();
        }
        double distanceSquared(double px,double pz,double best) {
            if(boxDistanceSquared(px,pz,minX,maxX,minZ,maxZ)>=best)return best;
            for(int i=0;i<x.length-1;i++)best=Math.min(best,pointDistanceSquared(px,pz,x[i],z[i],x[i+1],z[i+1]));
            return best;
        }
    }
    record OwnedAxis(double[] x,double[] z,double joinX,double joinZ,double radius) {}

    /** Immutable domain reused for seed, evolution, width fitting and the final bank check. */
    static final class Domain implements Corridor {
        final Corridor terrain;final OwnedAxis[] owned;final Obstacle[] obstacles;final AxisTree tree;
        final double startX,startZ,endX,endZ,exemptionSquared;final int firstCell,subjectCell;
        Domain(Corridor terrain,OwnedAxis[] owned,Obstacle[] obstacles,double startX,double startZ,double endX,double endZ,
               double exemptionRadius,int firstCell,int subjectCell) {
            this.terrain=terrain;this.owned=owned;this.obstacles=obstacles.clone();
            this.startX=startX;this.startZ=startZ;this.endX=endX;this.endZ=endZ;exemptionSquared=exemptionRadius*exemptionRadius;
            this.firstCell=firstCell;this.subjectCell=subjectCell;
            tree=obstacles.length==0?null:new AxisTree(this.obstacles,0,obstacles.length);
        }
        public double margin(double x,double z) {
            // A single floor projects exactly the same segments for margin and distance.
            // A joined tributary has separate distance rules and keeps the two queries.
            if(tree!=null&&terrain instanceof Floor f)return f.margin(x,z,this);
            double floor=terrain.margin(x,z);if(floor<0||tree==null)return floor;
            return restrict(x,z,floor,terrain.distance(x,z));
        }
        private double restrict(double x,double z,double floor,double base) {
            double own=distance(x,z,base),limit=own+1+2*floor;
            double other=StrictMath.sqrt(tree.nearest(this,x,z,limit*limit));
            return Math.min(floor,.5*(other-own-1));
        }
        public double distance(double x,double z) {
            return distance(x,z,terrain.distance(x,z));
        }
        private double distance(double x,double z,double base) {
            double best=base*base;
            for(var axis:owned) {
                double dx=x-axis.joinX,dz=z-axis.joinZ;if(dx*dx+dz*dz>axis.radius*axis.radius)continue;
                for(int i=0;i<axis.x.length-1;i++)best=Math.min(best,pointDistanceSquared(x,z,axis.x[i],axis.z[i],axis.x[i+1],axis.z[i+1]));
            }
            return StrictMath.sqrt(best);
        }
        boolean exempt(Obstacle obstacle,double x,double z) {
            double sx=x-startX,sz=z-startZ,ex=x-endX,ez=z-endZ;
            return obstacle.start&&sx*sx+sz*sz<exemptionSquared||obstacle.end&&ex*ex+ez*ez<exemptionSquared;
        }
        boolean owns(double x,double z) {
            if(tree==null)return true;
            double required=distance(x,z)+1,square=required*required;
            return tree.nearest(this,x,z,square)>=square;
        }
        void report(double x,double z) {
            var observer=domainProbe;if(observer==null)return;
            double required=distance(x,z)+1,best=required*required;int cell=-1;
            for(var obstacle:obstacles)if(!exempt(obstacle,x,z)) {
                double d=obstacle.distanceSquared(x,z,best);if(d<best){best=d;cell=obstacle.cell;}
            }
            observer.accept(new DomainDiagnostic(firstCell,subjectCell,cell,"immutable-domain",x,z,StrictMath.sqrt(best),required));
        }
    }

    /** A balanced deterministic BVH, at most 1024 leaf reaches and 16 edges per reach. */
    private static final class AxisTree {
        final double minX,maxX,minZ,maxZ;final AxisTree left,right;final Obstacle[] axes;final int from,to;
        AxisTree(Obstacle[] axes,int from,int to) {
            this.axes=axes;this.from=from;this.to=to;
            double ax=Double.POSITIVE_INFINITY,bx=Double.NEGATIVE_INFINITY,az=ax,bz=bx;
            for(int i=from;i<to;i++){ax=Math.min(ax,axes[i].minX);bx=Math.max(bx,axes[i].maxX);az=Math.min(az,axes[i].minZ);bz=Math.max(bz,axes[i].maxZ);}
            minX=ax;maxX=bx;minZ=az;maxZ=bz;
            if(to-from<=4){left=null;right=null;}
            else {
                boolean horizontal=bx-ax>=bz-az;
                Arrays.sort(axes,from,to,java.util.Comparator.comparingDouble(o->horizontal?o.minX+o.maxX:o.minZ+o.maxZ));
                int mid=(from+to)>>>1;left=new AxisTree(axes,from,mid);right=new AxisTree(axes,mid,to);
            }
        }
        double nearest(Domain domain,double x,double z,double best) {
            if(boxDistanceSquared(x,z,minX,maxX,minZ,maxZ)>=best)return best;
            if(left==null) {
                for(int i=from;i<to;i++)if(!domain.exempt(axes[i],x,z))best=axes[i].distanceSquared(x,z,best);
                return best;
            }
            double a=boxDistanceSquared(x,z,left.minX,left.maxX,left.minZ,left.maxZ);
            double b=boxDistanceSquared(x,z,right.minX,right.maxX,right.minZ,right.maxZ);
            if(a<=b){best=left.nearest(domain,x,z,best);return right.nearest(domain,x,z,best);}
            best=right.nearest(domain,x,z,best);return left.nearest(domain,x,z,best);
        }
    }

    private static double boxDistanceSquared(double x,double z,double minX,double maxX,double minZ,double maxZ) {
        double dx=Math.max(Math.max(minX-x,0),x-maxX),dz=Math.max(Math.max(minZ-z,0),z-maxZ);return dx*dx+dz*dz;
    }
    private static double pointDistanceSquared(double px,double pz,double ax,double az,double bx,double bz) {
        double dx=bx-ax,dz=bz-az,len=dx*dx+dz*dz,t=len<=1e-20?0:Noise.clamp(((px-ax)*dx+(pz-az)*dz)/len,0,1);
        double ex=px-ax-t*dx,ez=pz-az-t*dz;return ex*ex+ez*ez;
    }
    private static boolean touches(double[] x,double[] z,double px,double pz) {
        return StrictMath.hypot(x[0]-px,z[0]-pz)<.01||StrictMath.hypot(x[x.length-1]-px,z[z.length-1]-pz)<.01;
    }

    static Curve slice(MeanderGrowthLaw.Result r,double[] baseStation,int first,int last,double cellWidth) {
        return slice(r,baseStation,first,last,cellWidth,last-first);
    }
    static double targetSinuosity(double floorSpanInWidths) {
        return 1.2+1.2*Noise.smooth(Noise.clamp((floorSpanInWidths-2)/4,0,1));
    }
    static Curve slice(MeanderGrowthLaw.Result r,double[] baseStation,int first,int last,double cellWidth,int gradeSteps) {
        double lo=baseStation[first],hi=baseStation[last];
        var nodes=new java.util.TreeSet<Double>();
        // Preserve every hydraulic knot too: terrain pins must reproduce the grade's piecewise slope,
        // including a knot between two evolved geometry vertices.
        for(int j=first;j<=last;j++)nodes.add(baseStation[j]);
        for(int j=1;j<gradeSteps;j++) {
            double at=first+(last-first)*j/(double)gradeSteps;int low=Math.min(last-1,(int)at);
            nodes.add(Noise.lerp(baseStation[low],baseStation[low+1],at-low));
        }
        for(double u:r.station())if(u>lo+1e-8&&u<hi-1e-8)nodes.add(u);
        double[] stations=nodes.stream().mapToDouble(Double::doubleValue).toArray();int n=stations.length;
        double[] t=new double[n],x=new double[n],z=new double[n],width=new double[n],bend=new double[n];
        for(int i=0;i<n;i++) {
            double u=stations[i];int j=Math.clamp(interval(baseStation,u),first,last-1);
            t[i]=(j-first+(u-baseStation[j])/Math.max(1e-9,baseStation[j+1]-baseStation[j]))/(last-first);
            x[i]=interpolate(r.station(),r.x(),u)/cellWidth;z[i]=interpolate(r.station(),r.z(),u)/cellWidth;
            width[i]=interpolate(r.station(),r.width(),u);
            bend[i]=Noise.clamp(-interpolate(r.station(),r.curvature(),u)*width[i]*2,-1,1);
        }
        t[0]=0;t[n-1]=1;
        return new Curve(t,x,z,width,bend);
    }

    private static boolean within(Curve c,double[] x,double[] z,int first,int last,double shift,double cw) {
        double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=minX,maxZ=maxX;
        for(int i=first;i<=last;i++){minX=Math.min(minX,x[i]);maxX=Math.max(maxX,x[i]);minZ=Math.min(minZ,z[i]);maxZ=Math.max(maxZ,z[i]);}
        for(int i=0;i<c.x.length;i++)if(!Double.isFinite(c.x[i])||!Double.isFinite(c.z[i])||c.x[i]*cw<minX-shift||c.x[i]*cw>maxX+shift||c.z[i]*cw<minZ-shift||c.z[i]*cw>maxZ+shift)return false;
        return true;
    }

    /** Exact nearest-edge projection: returning arms are never reduced to a displacement from a chord. */
    static final class Curve {
        final double[] t,x,z,width,bend,room;
        final double length,maxWidth;
        /** Set to the predeclared stamp budget before the immutable bundle is published. */
        double optionalEnvelopeCap=Double.NaN;
        Curve(double[] t,double[] x,double[] z,double[] width,double[] bend) {
            this.t=t;this.x=x;this.z=z;this.width=width;this.bend=bend;
            room=new double[t.length];Arrays.fill(room,Double.POSITIVE_INFINITY);
            double length=0;for(int i=1;i<x.length;i++)length+=StrictMath.hypot(x[i]-x[i-1],z[i]-z[i-1]);this.length=length;
            maxWidth=Arrays.stream(width).max().orElse(0);
        }
        double x(double at){return interpolate(t,x,at);}
        double z(double at){return interpolate(t,z,at);}
        double width(double at){return interpolate(t,width,at);}
        double bend(double at){return interpolate(t,bend,at);}
        double room(double at){return interpolate(t,room,at);}
        void inFrame(PlanetGrid grid,double referenceX,double referenceZ) {
            double dx=RiverNetwork.unwrap(grid,x[0],referenceX)-x[0],dz=RiverNetwork.unwrap(grid,z[0],referenceZ)-z[0];
            for(int i=0;i<x.length;i++){x[i]+=dx;z[i]+=dz;}
        }
        long project(double gx,double gz) {
            double best=Double.POSITIVE_INFINITY,at=0,sign=1;
            for(int i=0;i<x.length-1;i++) {
                double dx=x[i+1]-x[i],dz=z[i+1]-z[i],len=dx*dx+dz*dz;
                double q=len<=1e-20?0:Noise.clamp(((gx-x[i])*dx+(gz-z[i])*dz)/len,0,1);
                double ex=gx-x[i]-dx*q,ez=gz-z[i]-dz*q,d=ex*ex+ez*ez;
                if(d<best) {best=d;at=t[i]+q*(t[i+1]-t[i]);sign=-ex*dz+ez*dx<0?-1:1;}
            }
            return ((long)Float.floatToIntBits((float)(sign*best))<<32)|(Float.floatToIntBits((float)at)&0xffffffffL);
        }
        /** Blend the contiguous local support at a corner. A fixed edge-count window jumps whenever
         * a short hydraulic knot changes its membership; remote returning arms must still stay separate. */
        double softParameter(long projection,double gx,double gz,double band) {
            double at=RiverNetwork.parameter(projection),best=StrictMath.sqrt(RiverNetwork.distanceSquared(projection));
            int center=interval(t,at);double sum=0,total=0;
            for(int direction=-1;direction<=1;direction+=2) {
                double bridge=1;
                for(int i=direction<0?center:center+1;i>=0&&i<x.length-1;i+=direction) {
                    double dx=x[i+1]-x[i],dz=z[i+1]-z[i],len=dx*dx+dz*dz;
                    double q=len<=1e-20?0:Noise.clamp(((gx-x[i])*dx+(gz-z[i])*dz)/len,0,1);
                    double d=StrictMath.hypot(gx-x[i]-q*dx,gz-z[i]-q*dz);
                    double weight=Noise.clamp(1-(d-best)/Math.max(1e-9,band),0,1);weight*=weight;
                    // A newly connected bend cannot suddenly contribute at full weight through
                    // a vanishing bridge. The minimum weight along this chain keeps that join continuous.
                    bridge=Math.min(bridge,weight);
                    if(bridge<=0)break;
                    sum+=bridge*(t[i]+q*(t[i+1]-t[i]));total+=bridge;
                }
            }
            return total>0?Noise.clamp(sum/total,0,1):at;
        }
    }

    /** Final acceptance is independent of request order. Every wet bank stays on the tested floor,
     * and nonlocal limbs cannot cross or merge water levels. Invalid runs keep their original geometry. */
    record WidthFit(Validation validation,double maximumReduction) {}
    static WidthFit fitWidths(MeanderGrowthLaw.Result r,Corridor floor,double[] baseStation,double[] baseWidth) {
        return fitWidths(r,floor,baseStation,baseWidth,false);
    }
    /** Reuse the existing width correlation control: a full-width change of one metre needs at least
     * widthCorrW metres of arc. This is a procedural transition limit, not a calibrated bank angle. */
    static final double MAX_WIDTH_SLOPE=1/MeanderGrowthOptions.FULL.widthCorrW();
    static WidthFit fitWidths(MeanderGrowthLaw.Result r,Corridor floor,double[] baseStation,double[] baseWidth,boolean longitudinal) {
        int n=r.x().length;double[] requested=r.width().clone();
        for(int i=0;i<n;i++)if(!Double.isFinite(r.x()[i])||!Double.isFinite(r.z()[i])||!(requested[i]>0)||!Double.isFinite(requested[i]))
            return new WidthFit(new Validation("invalid-node",i,-1,r.x()[i],r.z()[i],requested[i],0),0);
        var station=new MeanderGrowthLaw.Station() {
            public double width(double at){return interpolate(baseStation,baseWidth,at);}
            public double maximumWidth(double lo,double hi){return maximum(baseStation,baseWidth,lo,hi);}
            public boolean preserveEndWidths(){return true;}
            public double sinuosity(double at){return 1;}
        };
        double[] minimum=MeanderGrowthLaw.minimumWidths(r.station(),station);
        if(minimum[0]>baseWidth[0]+1e-8||minimum[n-1]>baseWidth[baseWidth.length-1]+1e-8)
            return new WidthFit(new Validation("fixed-end-width-envelope",0,n-1,r.x()[0],r.z()[0],minimum[0],baseWidth[0]),0);
        minimum[0]=baseWidth[0];minimum[n-1]=baseWidth[baseWidth.length-1];
        double[] arc=null,response=null;
        if(longitudinal) {
            arc=new double[n];double[] nominal=new double[n];
            for(int i=0;i<n;i++) {
                if(i>0) {
                    double distance=StrictMath.hypot(r.x()[i]-r.x()[i-1],r.z()[i]-r.z()[i-1]);
                    if(!(distance>1e-8)||!Double.isFinite(distance))return new WidthFit(new Validation("collapsed-edge",i-1,-1,r.x()[i],r.z()[i],distance,1e-8),0);
                    arc[i]=arc[i-1]+distance;
                }
                nominal[i]=interpolate(baseStation,baseWidth,r.station()[i]);
                if(!(nominal[i]>0)||!Double.isFinite(nominal[i]))return new WidthFit(new Validation("invalid-width",i,-1,r.x()[i],r.z()[i],nominal[i],0),0);
            }
            requested[0]=baseWidth[0];requested[n-1]=baseWidth[baseWidth.length-1];
            response=RiverWidthResponse.smooth(arc,requested,nominal,MeanderGrowthOptions.FULL.widthCorrW());
            // Propagate minima before fitting. A requested narrow spot must not force a fallback
            // when simply retaining enough width there can provide a valid fixed-end transition.
            minimum=RiverWidthResponse.minimum(arc,minimum,MAX_WIDTH_SLOPE);
        }
        for(int i=0;i<n;i++) {
            double upper=longitudinal&&i==0?baseWidth[0]:longitudinal&&i==n-1?baseWidth[baseWidth.length-1]:1.6*interpolate(baseStation,baseWidth,r.station()[i]);
            if(minimum[i]>upper+1e-8)return new WidthFit(new Validation("width-envelope",i,-1,r.x()[i],r.z()[i],minimum[i],upper),0);
            if(longitudinal)minimum[i]=Math.min(minimum[i],upper);
            r.width()[i]=response==null?Math.max(r.width()[i],minimum[i]):Noise.clamp(response[i],minimum[i],upper);
        }
        r.width()[0]=minimum[0];r.width()[n-1]=minimum[n-1];
        // A sample imposes a linear constraint on its two endpoint widths. Propagate only
        // reductions, apportioned through their remaining slack above the hydraulic minimum.
        // Fixed ends have zero slack. Re-sampling after narrowing catches the denser final grid.
        for(int pass=0;pass<4;pass++) {
            boolean changed=false;
            for(int i=0;i<n-1;i++) {
                double dx=r.x()[i+1]-r.x()[i],dz=r.z()[i+1]-r.z()[i],len=StrictMath.hypot(dx,dz);
                if(!(len>1e-8))return new WidthFit(new Validation("collapsed-edge",i,-1,r.x()[i],r.z()[i],len,1e-8),0);
                int samples=(int)Math.ceil(len/Math.max(2,Math.min(8,Math.min(r.width()[i],r.width()[i+1])*.25)));
                if(samples>128)return new WidthFit(new Validation("sample-budget",i,-1,r.x()[i],r.z()[i],samples,128),0);
                for(int j=0;j<=samples;j++) {
                    double t=j/(double)samples,px=Noise.lerp(r.x()[i],r.x()[i+1],t),pz=Noise.lerp(r.z()[i],r.z()[i+1],t);
                    double width=Noise.lerp(r.width()[i],r.width()[i+1],t);
                    if(bankMargin(floor,px,pz,-dz/len,dx/len,width)>=0)continue;
                    double min=Noise.lerp(minimum[i],minimum[i+1],t),margin=bankMargin(floor,px,pz,-dz/len,dx/len,min);
                    if(margin<0)return new WidthFit(new Validation("minimum-width-outside-floor",i,j,px,pz,margin,0),0);
                    double lo=min,hi=width;
                    for(int k=0;k<16;k++) {double mid=(lo+hi)*.5;if(bankMargin(floor,px,pz,-dz/len,dx/len,mid)>=0)lo=mid;else hi=mid;}
                    double allowed=Math.max(min,lo-.005),slack=width-min;
                    if(slack<=1e-12)return new WidthFit(new Validation("fixed-width-outside-floor",i,j,px,pz,width,allowed),0);
                    double keep=Noise.clamp(1-(width-allowed)/slack,0,1);
                    r.width()[i]=minimum[i]+(r.width()[i]-minimum[i])*keep;
                    r.width()[i+1]=minimum[i+1]+(r.width()[i+1]-minimum[i+1])*keep;
                    changed=true;
                }
            }
            if(!changed)break;
        }
        if(longitudinal) {
            double[] limited=RiverWidthResponse.constrain(arc,r.width(),minimum,MAX_WIDTH_SLOPE);
            if(limited==null)return new WidthFit(new Validation("width-transition",0,n-1,r.x()[0],r.z()[0],0,MAX_WIDTH_SLOPE),0);
            System.arraycopy(limited,0,r.width(),0,n);
        }
        double reduction=0;for(int i=0;i<n;i++)reduction=Math.max(reduction,requested[i]-r.width()[i]);
        return new WidthFit(VALID,reduction);
    }
    private static double bankMargin(Corridor floor,double x,double z,double nx,double nz,double width) {
        double half=width*.5;
        return Math.min(floor.margin(x,z),Math.min(floor.margin(x+nx*half,z+nz*half),floor.margin(x-nx*half,z-nz*half)));
    }

    static boolean valid(MeanderGrowthLaw.Result r,Corridor floor) {
        return validation(r,floor)==VALID;
    }
    static Validation validation(MeanderGrowthLaw.Result r,Corridor floor) {
        int n=r.x().length;
        if(n<2||n>MAX_NODES)return new Validation("node-budget",-1,-1,0,0,n,MAX_NODES);
        double[] arc=new double[n];
        for(int i=0;i<n;i++) {
            if(!Double.isFinite(r.x()[i])||!Double.isFinite(r.z()[i])||!Double.isFinite(r.width()[i])||r.width()[i]<=0)return new Validation("invalid-node",i,-1,r.x()[i],r.z()[i],r.width()[i],0);
            if(i>0) {
                if(!(r.station()[i]>r.station()[i-1]))return new Validation("nonmonotone-station",i,-1,r.x()[i],r.z()[i],r.station()[i]-r.station()[i-1],0);
                arc[i]=arc[i-1]+StrictMath.hypot(r.x()[i]-r.x()[i-1],r.z()[i]-r.z()[i-1]);
            }
        }
        for(int i=0;i<n-1;i++) {
            double dx=r.x()[i+1]-r.x()[i],dz=r.z()[i+1]-r.z()[i],len=arc[i+1]-arc[i];
            if(len<=1e-8)return new Validation("collapsed-edge",i,-1,r.x()[i],r.z()[i],len,1e-8);
            int count=(int)Math.ceil(len/Math.max(2,Math.min(8,Math.min(r.width()[i],r.width()[i+1])*.25)));
            if(count>128)return new Validation("sample-budget",i,-1,r.x()[i],r.z()[i],count,128);
            for(int j=0;j<=count;j++) {
                double t=j/(double)count,px=Noise.lerp(r.x()[i],r.x()[i+1],t),pz=Noise.lerp(r.z()[i],r.z()[i+1],t);
                double half=Noise.lerp(r.width()[i],r.width()[i+1],t)*.5;
                double center=floor.margin(px,pz),leftBank=floor.margin(px-dz/len*half,pz+dx/len*half),rightBank=floor.margin(px+dz/len*half,pz-dx/len*half);
                if(center<-.01)return new Validation("outside-center",i,j,px,pz,center,-.01);
                if(leftBank<-.01)return new Validation("outside-left-bank",i,j,px-dz/len*half,pz+dx/len*half,leftBank,-.01);
                if(rightBank<-.01)return new Validation("outside-right-bank",i,j,px+dz/len*half,pz-dx/len*half,rightBank,-.01);
            }
            for(int j=i+2;j<n-1;j++) {
                double gap=segmentDistance(r.x()[i],r.z()[i],r.x()[i+1],r.z()[i+1],r.x()[j],r.z()[j],r.x()[j+1],r.z()[j+1]);
                if(gap<1e-7)return new Validation("self-intersection",i,j,r.x()[i],r.z()[i],gap,1e-7);
                double wi=Math.max(r.width()[i],r.width()[i+1]),wj=Math.max(r.width()[j],r.width()[j+1]);
                double localArc=2*Math.max(wi,wj),clearance=.5*(wi+wj)+1;
                if(gap<clearance) {
                    // Midpoints are not physical neighbors when a long edge adjoins short refined
                    // ones. Test the portions that are actually remote along the river. Conversely,
                    // a local closest pair cannot exempt a farther overlapping returning limb.
                    double remote=arc[j]-arc[i+1]>localArc?gap:remoteSegmentDistance(
                            r.x()[i],r.z()[i],r.x()[i+1],r.z()[i+1],r.x()[j],r.z()[j],r.x()[j+1],r.z()[j+1],
                            arc[j]-arc[i],localArc);
                    if(remote<clearance)return new Validation("wet-neck",i,j,r.x()[i],r.z()[i],remote,clearance);
                }
            }
        }
        return VALID;
    }

    static double segmentDistance(double ax,double az,double bx,double bz,double cx,double cz,double dx,double dz) {
        double a=cross(bx-ax,bz-az,cx-ax,cz-az),b=cross(bx-ax,bz-az,dx-ax,dz-az);
        double c=cross(dx-cx,dz-cz,ax-cx,az-cz),d=cross(dx-cx,dz-cz,bx-cx,bz-cz);
        if(((a>0&&b<0)||(a<0&&b>0))&&((c>0&&d<0)||(c<0&&d>0)))return 0;
        return Math.min(Math.min(pointDistance(ax,az,cx,cz,dx,dz),pointDistance(bx,bz,cx,cz,dx,dz)),
                Math.min(pointDistance(cx,cz,ax,az,bx,bz),pointDistance(dx,dz,ax,az,bx,bz)));
    }

    /**
     * Distance between the portions of two NONINTERSECTING, positive-length segments whose actual
     * downstream arc separation exceeds localArc. The caller must perform the independent
     * intersection test first. In parameters s,t in [0,1], the permitted domain is the square
     * clipped by arcGap + t*LB - s*LA >= localArc. A positive minimum of the squared affine
     * distance is on that polygon's boundary (parallel minima also reach it). Its four clipped
     * box edges and the arc-limit edge therefore give the exact answer in constant work.
     */
    static double remoteSegmentDistance(double ax,double az,double bx,double bz,double cx,double cz,double dx,double dz,
                                        double arcGap,double localArc) {
        double ux=bx-ax,uz=bz-az,vx=dx-cx,vz=dz-cz,la=StrictMath.hypot(ux,uz),lb=StrictMath.hypot(vx,vz);
        if(arcGap+lb<=localArc)return Double.POSITIVE_INFINITY;
        double px=ax-cx,pz=az-cz,best=Double.POSITIVE_INFINITY;
        double lo=Math.max(0,(localArc-arcGap)/lb);
        if(lo<=1)best=Math.min(best,differenceEdgeDistanceSquared(px-lo*vx,pz-lo*vz,px-vx,pz-vz)); // s=0
        lo=Math.max(0,(localArc-arcGap+la)/lb);
        if(lo<=1)best=Math.min(best,differenceEdgeDistanceSquared(px+ux-lo*vx,pz+uz-lo*vz,px+ux-vx,pz+uz-vz)); // s=1
        double hi=Math.min(1,(arcGap-localArc)/la);
        if(hi>=0)best=Math.min(best,differenceEdgeDistanceSquared(px,pz,px+hi*ux,pz+hi*uz)); // t=0
        hi=Math.min(1,(arcGap+lb-localArc)/la);
        if(hi>=0)best=Math.min(best,differenceEdgeDistanceSquared(px-vx,pz-vz,px+hi*ux-vx,pz+hi*uz-vz)); // t=1
        lo=Math.max(0,(arcGap-localArc)/la);hi=Math.min(1,(arcGap+lb-localArc)/la);
        if(lo<=hi) {
            double t0=Noise.clamp((localArc-arcGap+lo*la)/lb,0,1),t1=Noise.clamp((localArc-arcGap+hi*la)/lb,0,1);
            best=Math.min(best,differenceEdgeDistanceSquared(px+lo*ux-t0*vx,pz+lo*uz-t0*vz,px+hi*ux-t1*vx,pz+hi*uz-t1*vz));
        }
        return StrictMath.sqrt(best);
    }
    /** Minimum squared norm along an affine difference-vector edge, with no allocation. */
    private static double differenceEdgeDistanceSquared(double ax,double az,double bx,double bz) {
        double dx=bx-ax,dz=bz-az,square=dx*dx+dz*dz,t=square<=1e-24?0:Noise.clamp(-(ax*dx+az*dz)/square,0,1);
        double x=ax+t*dx,z=az+t*dz;return x*x+z*z;
    }
    private static double cross(double ax,double az,double bx,double bz){return ax*bz-az*bx;}
    private static double sinuosity(double[] x,double[] z) {
        double length=0;for(int i=1;i<x.length;i++)length+=StrictMath.hypot(x[i]-x[i-1],z[i]-z[i-1]);
        return length/Math.max(1e-9,StrictMath.hypot(x[x.length-1]-x[0],z[z.length-1]-z[0]));
    }
    private static double pointDistance(double px,double pz,double ax,double az,double bx,double bz) {
        double dx=bx-ax,dz=bz-az,len=dx*dx+dz*dz,t=len<=1e-20?0:Noise.clamp(((px-ax)*dx+(pz-az)*dz)/len,0,1);
        return StrictMath.hypot(px-ax-t*dx,pz-az-t*dz);
    }

    interface Corridor {
        double margin(double x,double z);
        double distance(double x,double z);
    }

    /** The tributary may enter the trunk floor only in the local shared-junction neighborhood. */
    record JoinedFloor(Floor tributary,Floor main,double joinX,double joinZ,double radius) implements Corridor {
        public double margin(double x,double z) {
            double inside=radius-StrictMath.hypot(x-joinX,z-joinZ);
            return Math.max(tributary.margin(x,z),Math.min(main.margin(x,z),inside));
        }
        public double distance(double x,double z) {
            return StrictMath.hypot(x-joinX,z-joinZ)<=radius?Math.min(tributary.distance(x,z),main.distance(x,z)):tributary.distance(x,z);
        }
    }

    /** The fixed terrain-tested corridor, spatially indexed so a cache miss does not scan the whole stem at each step. */
    static final class Floor implements Corridor {
        final double[] x,z,left,right;final double cap,bucket;final int x0,z0,nx,nz;final int[][] bins;
        Floor(double[] x,double[] z,double[] left,double[] right,double cap,double bucket) {
            this.x=x;this.z=z;this.left=left;this.right=right;this.cap=cap;this.bucket=bucket;
            double minX=Arrays.stream(x).min().orElseThrow(),maxX=Arrays.stream(x).max().orElseThrow();
            double minZ=Arrays.stream(z).min().orElseThrow(),maxZ=Arrays.stream(z).max().orElseThrow();
            x0=(int)Math.floor((minX-cap)/bucket);z0=(int)Math.floor((minZ-cap)/bucket);
            nx=(int)Math.floor((maxX+cap)/bucket)-x0+1;nz=(int)Math.floor((maxZ+cap)/bucket)-z0+1;
            bins=new int[nx*nz][];
            for(int i=0;i<x.length-1;i++) {
                double pad=Math.min(cap,Math.max(Math.max(left[i],left[i+1]),Math.max(right[i],right[i+1])));
                int a=(int)Math.floor((Math.min(x[i],x[i+1])-pad)/bucket)-x0,b=(int)Math.floor((Math.max(x[i],x[i+1])+pad)/bucket)-x0;
                int c=(int)Math.floor((Math.min(z[i],z[i+1])-pad)/bucket)-z0,d=(int)Math.floor((Math.max(z[i],z[i+1])+pad)/bucket)-z0;
                for(int bz=c;bz<=d;bz++)for(int bx=a;bx<=b;bx++) {
                    int at=bz*nx+bx;int[] old=bins[at];int count=old==null?0:old.length;
                    bins[at]=old==null?new int[1]:Arrays.copyOf(old,count+1);bins[at][count]=i;
                }
            }
        }
        public double margin(double px,double pz) {return margin(px,pz,null);}
        private double margin(double px,double pz,Domain domain) {
            int bx=(int)Math.floor(px/bucket)-x0,bz=(int)Math.floor(pz/bucket)-z0;
            if(bx<0||bz<0||bx>=nx||bz>=nz)return -1;
            int[] nearby=bins[bz*nx+bx];if(nearby==null)return -1;
            double margin=Double.NEGATIVE_INFINITY,best=Double.POSITIVE_INFINITY;
            for(int i:nearby) {
                double dx=x[i+1]-x[i],dz=z[i+1]-z[i],len=dx*dx+dz*dz;
                double t=len<=1e-20?0:Noise.clamp(((px-x[i])*dx+(pz-z[i])*dz)/len,0,1);
                double ex=px-x[i]-t*dx,ez=pz-z[i]-t*dz,d=ex*ex+ez*ez;
                best=Math.min(best,d);
                double length=StrictMath.sqrt(len),dist=StrictMath.sqrt(d);
                double lateral=length>1e-10?(-ex*dz+ez*dx)/length:0;
                double axial=length>1e-10?(ex*dx+ez*dz)/length:dist;
                double l=Noise.lerp(left[i],left[i+1],t),r=Noise.lerp(right[i],right[i+1],t);
                // This capsule exactly retains each asymmetric cross-section. Its offset round
                // end cap is continuous even when L != R; all caps retain the pretraced bounds.
                double section=.5*(l+r)-StrictMath.hypot(lateral-.5*(l-r),axial);
                margin=Math.max(margin,Math.min(cap-dist,section));
            }
            // Match Floor.distance, including its square root before the owned-axis comparison.
            return domain==null||margin<0?margin:domain.restrict(px,pz,margin,StrictMath.sqrt(best));
        }
        public double distance(double px,double pz) {
            int bx=(int)Math.floor(px/bucket)-x0,bz=(int)Math.floor(pz/bucket)-z0;
            if(bx<0||bz<0||bx>=nx||bz>=nz||bins[bz*nx+bx]==null)return Double.POSITIVE_INFINITY;
            double best=Double.POSITIVE_INFINITY;
            for(int i:bins[bz*nx+bx])best=Math.min(best,pointDistanceSquared(px,pz,x[i],z[i],x[i+1],z[i+1]));
            return StrictMath.sqrt(best);
        }
    }

    static int interval(double[] xs,double x) {
        int at=Arrays.binarySearch(xs,x);if(at<0)at=-at-2;return Math.clamp(at,0,xs.length-2);
    }
    static double interpolate(double[] xs,double[] ys,double x) {
        int i=interval(xs,x);double f=Noise.clamp((x-xs[i])/Math.max(1e-12,xs[i+1]-xs[i]),0,1);return Noise.lerp(ys[i],ys[i+1],f);
    }
    private static double maximum(double[] xs,double[] ys,double lo,double hi) {
        double max=Math.max(interpolate(xs,ys,lo),interpolate(xs,ys,hi));
        for(int i=interval(xs,lo)+1;i<xs.length&&xs[i]<hi;i++)max=Math.max(max,ys[i]);
        return max;
    }
}
