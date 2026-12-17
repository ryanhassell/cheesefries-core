package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Bounded extraction of native surface-river cross sections affected by an accepted karst transfer.
 *
 * <p>The extractor does not search the river catalogue. It starts with the physically accepted entries in
 * {@link KarstTransferAuthority}, follows the fixed drainage chain from each sink to its named receiver, and samples
 * one finite station in the middle of each stored curve segment. Bed elevations are the top faces of actual integer
 * block columns; water elevations are the top faces of the highest natural source-water blocks. The stage solver sees
 * the same native depths in a station-local datum, so a one-block along-channel grade introduced by raster projection
 * is retained rather than mistaken for standing water across the channel. No terrain, water, or river metadata is
 * changed here.</p>
 *
 * <p>A station is retained only when its wet cross section belongs exclusively to the named {@link RiverNetwork}
 * reach. Lake, sea, and overlapping-reach water therefore cannot be silently fitted as that reach's channel. Falls,
 * rapids, and lakes retain explicit exclusions for {@link KarstRiverStages}; a closed drainage cell rejects the
 * transfer because it has no through-flow reach.</p>
 */
public final class KarstRiverSections {
    public static final int TRANSFER_CAP=256;
    public static final int CELL_CAP=64;
    public static final int STATIONS_PER_CELL=RiverNetwork.STEPS;
    public static final int SECTION_HALF_CAP=96;
    public static final int TOTAL_SECTION_CAP=4096;
    public static final double SAMPLE_SPACING=1;
    private static final double[] PARAMETERS=parameters();
    private static final double TANGENT_DT=1.0/4096;
    private static final int NO_SURFACE=Integer.MIN_VALUE;

    public enum Refusal {
        NONE, TRANSFER_CAP_EXCEEDED, TOTAL_SECTION_CAP_EXCEEDED, SHARED_REACH, TRACE_LIMIT,
        RECEIVER_NOT_DOWNSTREAM, CLOSED_CELL, NO_RIVER_REACH,
        INVALID_FLOW, NO_VALID_STATION, INVALID_NORMAL, DRY_CENTRE, BANK_CAP, FOREIGN_REACH, STANDING_WATER,
        SEA, DISJOINT_WATER
    }

    /** One exact integer column sampled at an equal-spaced point on the reach normal. */
    public record BedSample(int offset,double sampleX,double sampleZ,int blockX,int blockZ,int bedSurfaceY,
                            int normalizedBedSurfaceY,int actualSurfaceY,int sourceSurfaceY,int reachSurfaceY,
                            int ownerCell,double ownerRatio,long reachProjection,
                            List<Integer> contributingReaches,boolean governed,boolean wet) {
        public BedSample {contributingReaches=List.copyOf(contributingReaches);}
        public int overlappingReaches(){return contributingReaches.size();}
    }

    /** Exact per-column evidence for a later full StageField; no terrain or water is authored by this query. */
    public record Column(int reachCell,int x,int z,int bedSurfaceY,int actualSurfaceY,int sourceSurfaceY,int reachSurfaceY,
                         int ownerCell,double ownerRatio,long reachProjection,double reachParameter,
                         List<Integer> contributingReaches,KarstRiverStages.Exclusion exclusion,
                         boolean governed,boolean lake,boolean sea) {
        public Column {contributingReaches=List.copyOf(contributingReaches);}
        public int overlappingReaches(){return contributingReaches.size();}
    }

    /** A rejected finite station. Other stations on the same reach may still provide a valid section. */
    public record Attempt(int reachCell,int ordinal,double parameter,Refusal refusal,String detail) {}

    /**
     * A native section and the exact evidence used to build its stage input. Coordinates are block-space coordinates;
     * tangent and normal are unit vectors in that space. The bed list runs from one containing bank to the other.
     */
    public record Section(int id,int downstreamId,long transferId,int systemId,int sinkCell,int receiverCell,
                          int reachCell,int stationOrdinal,double parameter,long projection,
                          double worldX,double worldZ,double tangentX,double tangentZ,double normalX,double normalZ,
                          int naturalSurfaceY,double baseFlowM3PerYear,double ledgerOutgoingFlowM3PerYear,
                          double localFlowM3PerYear,double flowRatio,
                          KarstRiverStages.Exclusion exclusion,List<BedSample> samples,
                          KarstRiverStages.Reach stageInput) {
        public Section {samples=List.copyOf(samples);}
        /** Compatibility for the first diagnostic preview; this is the local station flow, not the cell ledger value. */
        @Deprecated public double outgoingFlowM3PerYear(){return localFlowM3PerYear;}
    }

    /** One authority entry, either with a complete ordered station chain or a fail-closed refusal. */
    public record Analysis(KarstTransfers.Source source,List<Integer> reachCells,List<Section> sections,
                           List<Attempt> attempts,Refusal refusal,String detail) {
        public Analysis {
            reachCells=List.copyOf(reachCells);sections=List.copyOf(sections);attempts=List.copyOf(attempts);
        }
        public boolean accepted() {return refusal==Refusal.NONE&&!sections.isEmpty();}
    }

    record Owner(int cell,double ratio,long projection,int surfaceY,List<Integer> contributors) {
        Owner {contributors=List.copyOf(contributors);}
    }
    private record OwnerCandidate(int cell,double ratio,long projection) {}
    private record Draft(long transferId,int systemId,int sinkCell,int receiverCell,int reachCell,int stationOrdinal,
                         double parameter,long projection,double worldX,double worldZ,double tangentX,double tangentZ,
                         double normalX,double normalZ,int naturalSurfaceY,double baseFlow,double outgoingFlow,
                         double localFlow,double ratio,KarstRiverStages.Exclusion exclusion,List<BedSample> samples) {}
    private record Raw(KarstTransfers.Source source,List<Integer> cells,List<Draft> sections,List<Attempt> attempts,
                       Refusal refusal,String detail) {}
    private record SampleResult(Draft section,Refusal refusal,String detail) {}

    private final List<Analysis> analyses;
    private final List<Section> sections;
    private final PlanetModel model;

    public static KarstRiverSections of(PlanetModel model) {
        if(model==null)throw new IllegalArgumentException("null planet");
        var held=model.derived(KarstRiverSections.class);
        return held!=null?held:model.derive(KarstRiverSections.class,new KarstRiverSections(model));
    }

    private KarstRiverSections(PlanetModel model) {
        this.model=model;
        var authority=KarstTransferAuthority.of(model);
        var entries=new ArrayList<>(authority.entries());
        entries.sort(Comparator.comparingLong(entry->entry.source().id()));
        var raw=new ArrayList<Raw>();
        if(entries.size()>TRANSFER_CAP) {
            for(var entry:entries)raw.add(new Raw(entry.source(),List.of(),List.of(),List.of(),
                    Refusal.TRANSFER_CAP_EXCEEDED,"accepted authority entries="+entries.size()+" cap="+TRANSFER_CAP));
        } else {
            int total=0;
            for(var entry:entries) {
                var result=extract(model,authority.ledger(),entries,entry);
                total+=result.sections().size();
                raw.add(result);
            }
            if(total>TOTAL_SECTION_CAP)for(int i=0;i<raw.size();i++) {
                var result=raw.get(i);
                raw.set(i,new Raw(result.source(),result.cells(),List.of(),result.attempts(),
                        Refusal.TOTAL_SECTION_CAP_EXCEEDED,"total sections="+total+" cap="+TOTAL_SECTION_CAP));
            } else rejectSharedReaches(raw);
        }

        var built=new ArrayList<Analysis>();
        var all=new ArrayList<Section>();
        int nextId=0;
        for(var result:raw) {
            if(result.refusal()!=Refusal.NONE) {
                built.add(new Analysis(result.source(),result.cells(),List.of(),result.attempts(),
                        result.refusal(),result.detail()));
                continue;
            }
            int base=nextId;
            var made=new ArrayList<Section>();
            for(int i=0;i<result.sections().size();i++) {
                var draft=result.sections().get(i);
                int id=base+i,downstream=i+1<result.sections().size()?id+1:-1;
                double[] bed=draft.samples().stream().mapToDouble(BedSample::normalizedBedSurfaceY).toArray();
                var input=new KarstRiverStages.Reach(id,downstream,
                        new KarstRiverStages.CrossSection(bed,SAMPLE_SPACING),draft.naturalSurfaceY(),
                        draft.ratio(),draft.exclusion());
                made.add(new Section(id,downstream,draft.transferId(),draft.systemId(),draft.sinkCell(),
                        draft.receiverCell(),draft.reachCell(),draft.stationOrdinal(),draft.parameter(),
                        draft.projection(),draft.worldX(),draft.worldZ(),draft.tangentX(),draft.tangentZ(),
                        draft.normalX(),draft.normalZ(),draft.naturalSurfaceY(),draft.baseFlow(),draft.outgoingFlow(),
                        draft.localFlow(),draft.ratio(),draft.exclusion(),draft.samples(),input));
            }
            nextId+=made.size();all.addAll(made);
            built.add(new Analysis(result.source(),result.cells(),made,result.attempts(),Refusal.NONE,""));
        }
        analyses=List.copyOf(built);sections=List.copyOf(all);
    }

    /** A downstream station influenced by two transfers needs one combined hydraulic graph, never two block responses. */
    private static void rejectSharedReaches(ArrayList<Raw> raw) {
        boolean[] shared=new boolean[raw.size()];
        for(int i=0;i<raw.size();i++) {
            var a=raw.get(i);if(a.refusal()!=Refusal.NONE)continue;
            for(int j=i+1;j<raw.size();j++) {
                var b=raw.get(j);if(b.refusal()!=Refusal.NONE)continue;
                boolean intersects=false;
                for(int cell:a.cells())if(b.cells().contains(cell)){intersects=true;break;}
                if(intersects){shared[i]=true;shared[j]=true;}
            }
        }
        for(int i=0;i<raw.size();i++)if(shared[i]) {
            var result=raw.get(i);
            raw.set(i,new Raw(result.source(),result.cells(),List.of(),result.attempts(),Refusal.SHARED_REACH,
                    "affected reach chain overlaps another accepted transfer"));
        }
    }

    private static Raw extract(PlanetModel model,KarstTransfers.Ledger ledger,
                               List<KarstTransferAuthority.Entry> entries,KarstTransferAuthority.Entry entry) {
        var source=entry.source();
        var cells=trace(model,source);
        if(cells.refusal()!=Refusal.NONE)
            return new Raw(source,cells.cells(),List.of(),List.of(),cells.refusal(),cells.detail());
        var made=new ArrayList<Draft>();
        var attempts=new ArrayList<Attempt>();
        for(int cell:cells.cells()) {
            if(model.drainage.closed(cell))
                return new Raw(source,cells.cells(),List.of(),attempts,Refusal.CLOSED_CELL,"closed cell "+cell);
            if(!model.rivers.contains(cell))
                return new Raw(source,cells.cells(),List.of(),attempts,Refusal.NO_RIVER_REACH,"no reach at cell "+cell);
            double base=ledger.baseFlowM3PerYear(cell),outgoing=ledger.outgoingFlowM3PerYear(cell);
            if(!Double.isFinite(base)||!Double.isFinite(outgoing)||base<=0||outgoing<0)
                return new Raw(source,cells.cells(),List.of(),attempts,Refusal.INVALID_FLOW,
                        "cell="+cell+" base="+base+" outgoing="+outgoing);
            int retained=0;
            for(int ordinal=0;ordinal<PARAMETERS.length;ordinal++) {
                double parameter=PARAMETERS[ordinal];
                var sampled=sample(model,source,cells.cells(),entries,cell,ordinal,parameter,base,outgoing);
                if(sampled.section()!=null) {made.add(sampled.section());retained++;}
                else attempts.add(new Attempt(cell,ordinal,parameter,sampled.refusal(),sampled.detail()));
            }
            if(retained==0)return new Raw(source,cells.cells(),List.of(),attempts,Refusal.NO_VALID_STATION,
                    "all "+STATIONS_PER_CELL+" stations rejected in reach "+cell);
        }
        return new Raw(source,cells.cells(),List.copyOf(made),List.copyOf(attempts),Refusal.NONE,"");
    }

    private record Trace(List<Integer> cells,Refusal refusal,String detail) {}
    private static Trace trace(PlanetModel model,KarstTransfers.Source source) {
        var cells=new ArrayList<Integer>();
        int cell=source.sinkCell();
        for(int step=0;step<CELL_CAP;step++) {
            cells.add(cell);
            if(cell==source.receiverCell())return new Trace(List.copyOf(cells),Refusal.NONE,"");
            int next=model.drainage.downstream(cell);
            if(next<0)return new Trace(List.copyOf(cells),Refusal.RECEIVER_NOT_DOWNSTREAM,
                    "surface path ended before receiver "+source.receiverCell());
            cell=next;
        }
        return new Trace(List.copyOf(cells),Refusal.TRACE_LIMIT,"receiver not reached in "+CELL_CAP+" cells");
    }

    private static SampleResult sample(PlanetModel model,KarstTransfers.Source source,List<Integer> affectedCells,
                                       List<KarstTransferAuthority.Entry> entries,int cell,int ordinal,
                                       double parameter,double base,double outgoing) {
        var river=model.rivers;var grid=model.grid;
        KarstRiverStages.Exclusion exclusion=exclusion(model,cell);
        var point=river.point(cell,parameter);
        var centre=grid.block(grid.face(cell),point.x(),point.z());
        double low=Math.max(0,parameter-TANGENT_DT),high=Math.min(1,parameter+TANGENT_DT);
        var a=river.point(cell,low);var b=river.point(cell,high);
        var aw=grid.block(grid.face(cell),a.x(),a.z());var bw=grid.block(grid.face(cell),b.x(),b.z());
        double tx=bw[0]-aw[0],tz=bw[1]-aw[1],length=Math.hypot(tx,tz);
        if(!Double.isFinite(length)||length<1e-9)
            return rejected(Refusal.INVALID_NORMAL,"zero tangent at cell="+cell+" t="+parameter);
        tx/=length;tz/=length;double nx=-tz,nz=tx;
        int centreX=(int)Math.floor(centre[0]),centreZ=(int)Math.floor(centre[1]);
        var centreColumn=column(model,cell,centreX,centreZ,affectedCells);
        int naturalSurface=centreColumn.sourceSurfaceY();
        if(!centreColumn.governed())
            return rejected(Refusal.FOREIGN_REACH,"centre owner="+centreColumn.ownerCell()+" contributors="
                    +centreColumn.contributingReaches()+" ratio="+centreColumn.ownerRatio()+" source/combined="
                    +centreColumn.sourceSurfaceY()+"/"+owner(model,centreX,centreZ).surfaceY()+" expected="+cell);
        if(centreColumn.bedSurfaceY()>=naturalSurface)
            return rejected(Refusal.DRY_CENTRE,"dry centre "+centreX+","+centreZ);
        if(centreColumn.sea())
            return rejected(Refusal.SEA,"sea-level water at "+centreX+","+centreZ);
        if(exclusion!=KarstRiverStages.Exclusion.LAKE&&centreColumn.lake())
            return rejected(Refusal.STANDING_WATER,"lake water at centre "+centreX+","+centreZ);

        var across=new ArrayList<BedSample>(SECTION_HALF_CAP*2+1);
        int centreIndex=SECTION_HALF_CAP;
        for(int offset=-SECTION_HALF_CAP;offset<=SECTION_HALF_CAP;offset++) {
            double sx=centre[0]+nx*offset,sz=centre[1]+nz*offset;
            int bx=(int)Math.floor(sx),bz=(int)Math.floor(sz);
            var column=column(model,cell,bx,bz,affectedCells);
            boolean wet=column.actualSurfaceY()!=NO_SURFACE&&column.bedSurfaceY()<column.actualSurfaceY();
            int localSurface=wet?column.actualSurfaceY():column.reachSurfaceY();
            int normalizedBed=column.bedSurfaceY()+naturalSurface-localSurface;
            across.add(new BedSample(offset,sx,sz,bx,bz,column.bedSurfaceY(),normalizedBed,
                    column.actualSurfaceY(),column.sourceSurfaceY(),column.reachSurfaceY(),column.ownerCell(),column.ownerRatio(),
                    column.reachProjection(),column.contributingReaches(),column.governed(),wet));
        }
        int left=centreIndex,right=centreIndex;
        while(left>=0&&across.get(left).wet())left--;
        while(right<across.size()&&across.get(right).wet())right++;
        if(left<0||right>=across.size())
            return rejected(Refusal.BANK_CAP,"containing bank not found within "+SECTION_HALF_CAP+" blocks");
        if(right-left+1<3)return rejected(Refusal.DRY_CENTRE,"native wet run has no interior");
        var section=new ArrayList<BedSample>(across.subList(left,right+1));
        if(section.getFirst().normalizedBedSurfaceY()<naturalSurface
                ||section.getLast().normalizedBedSurfaceY()<naturalSurface)
            return rejected(Refusal.BANK_CAP,"first dry columns do not contain the named reach stage");
        int wetRuns=0;boolean wasWet=false;
        for(var sampled:section) {
            boolean wet=sampled.wet();
            if(wet&&!wasWet)wetRuns++;wasWet=wet;
            if(!wet)continue;
            if(!sampled.governed())
                return rejected(Refusal.FOREIGN_REACH,"physical water is not governed by the affected chain at "
                        +sampled.blockX()+","+sampled.blockZ()+" owner="+sampled.ownerCell()+" contributors="
                        +sampled.contributingReaches()+" actual/source/reach="+sampled.actualSurfaceY()+"/"
                        +sampled.sourceSurfaceY()+"/"+sampled.reachSurfaceY());
            if(sampled.ownerCell()!=cell||sampled.ownerRatio()>=1)
                return rejected(Refusal.FOREIGN_REACH,"wet owner="+sampled.ownerCell()+" overlaps="
                        +sampled.contributingReaches()+" ratio="+sampled.ownerRatio()+" expected="+cell+" at "
                        +sampled.blockX()+","+sampled.blockZ());
            var column=column(model,cell,sampled.blockX(),sampled.blockZ(),affectedCells);
            if(exclusion!=KarstRiverStages.Exclusion.LAKE&&column.lake())
                return rejected(Refusal.STANDING_WATER,"lake-contaminated wet sample at "+sampled.blockX()+","
                        +sampled.blockZ());
        }
        if(wetRuns!=1)return rejected(Refusal.DISJOINT_WATER,"native wet runs="+wetRuns);
        // The station is requested at the finite parameter above, but this packed projection is the exact governing
        // reach projection of the integer centre column whose native blocks supplied the section.
        long projection=centreColumn.reachProjection();
        double localFlow=localFlow(model,entries,cell,RiverNetwork.parameter(projection),outgoing);
        double tolerance=Math.max(1e-9,Math.abs(base)*1e-12);
        if(!Double.isFinite(localFlow)||localFlow<0||localFlow>base+tolerance)
            return rejected(Refusal.INVALID_FLOW,"station cell="+cell+" t="+RiverNetwork.parameter(projection)
                    +" base="+base+" ledgerOutgoing="+outgoing+" local="+localFlow);
        double ratio=Noise.clamp(localFlow/base,0,1);
        return new SampleResult(new Draft(source.id(),source.systemId(),source.sinkCell(),source.receiverCell(),cell,
                ordinal,parameter,projection,centre[0],centre[1],tx,tz,nx,nz,naturalSurface,base,outgoing,
                localFlow,ratio,exclusion,List.copyOf(section)),Refusal.NONE,"");
    }

    private static SampleResult rejected(Refusal refusal,String detail) {
        return new SampleResult(null,refusal,detail);
    }

    private static double[] parameters() {
        double[] parameters=new double[RiverNetwork.STEPS];
        for(int i=0;i<parameters.length;i++)parameters[i]=(i+.5)/parameters.length;
        return parameters;
    }

    private static KarstRiverStages.Exclusion exclusion(PlanetModel model,int reachCell) {
        return model.lakes.lake(reachCell)>=0?KarstRiverStages.Exclusion.LAKE
                :model.rivers.waterfall(reachCell)!=null?KarstRiverStages.Exclusion.FALL
                :model.rivers.rapid(reachCell)!=null?KarstRiverStages.Exclusion.RAPID:KarstRiverStages.Exclusion.NONE;
    }

    /** Reconstructs flow at this physical station from the cell ledger and exact accepted cave interfaces. */
    private static double localFlow(PlanetModel model,List<KarstTransferAuthority.Entry> entries,int reachCell,
                                    double stationParameter,double ledgerOutgoing) {
        var sinkParameters=new ArrayList<Double>();var sinkFlows=new ArrayList<Double>();
        var receiverParameters=new ArrayList<Double>();var receiverFlows=new ArrayList<Double>();
        for(var entry:entries) {
            var source=entry.source();double captured=source.capturedM3PerYear();
            if(source.sinkCell()==reachCell) {
                sinkParameters.add(eventParameter(model,reachCell,entry.connection().sinkInterface()));
                sinkFlows.add(captured);
            }
            if(source.receiverCell()==reachCell) {
                receiverParameters.add(eventParameter(model,reachCell,entry.connection().receiverInterface()));
                receiverFlows.add(captured);
            }
        }
        return timedFlow(ledgerOutgoing,stationParameter,sinkParameters.stream().mapToDouble(Double::doubleValue).toArray(),
                sinkFlows.stream().mapToDouble(Double::doubleValue).toArray(),
                receiverParameters.stream().mapToDouble(Double::doubleValue).toArray(),
                receiverFlows.stream().mapToDouble(Double::doubleValue).toArray());
    }

    /** Small pure seam for exact within-cell capture/credit timing tests. */
    static double timedFlow(double ledgerOutgoing,double stationParameter,
                            double[] sinkParameters,double[] sinkFlows,
                            double[] receiverParameters,double[] receiverFlows) {
        if(sinkParameters.length!=sinkFlows.length||receiverParameters.length!=receiverFlows.length)
            throw new IllegalArgumentException("event coordinate/flow mismatch");
        double flow=ledgerOutgoing;
        for(int i=0;i<sinkParameters.length;i++)if(stationParameter<sinkParameters[i])flow+=sinkFlows[i];
        for(int i=0;i<receiverParameters.length;i++)if(stationParameter<receiverParameters[i])flow-=receiverFlows[i];
        return flow;
    }

    static double eventParameter(PlanetModel model,int reachCell,KarstHydrologicConnections.Cell event) {
        if(event==null)throw new IllegalArgumentException("accepted transfer has no physical interface");
        var face=model.grid.facePoint(event.x(),event.z());
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        return RiverNetwork.parameter(model.rivers.project(reachCell,gx,gz));
    }

    private static Column column(PlanetModel model,int reachCell,int x,int z,List<Integer> affectedCells) {
        if(reachCell<0||reachCell>=model.grid.count||!model.rivers.contains(reachCell))
            throw new IllegalArgumentException("inactive river reach "+reachCell);
        var sample=model.column(x,z);var own=owner(model,x,z);
        var face=model.grid.facePoint(x,z);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        long projection=model.rivers.project(reachCell,gx,gz);
        int reachSurface=(int)Math.floor(model.rivers.gradeAt(reachCell,projection,gx,gz))+1;
        int actualSurface=actualSurface(sample);
        int sourceSurface=sourceSurface(sample);
        boolean lake=model.lakeAt(x,z,sample.height())>=0;
        boolean sea=actualSurface==model.config.seaLevel()+1;
        boolean contributorsAllowed=!own.contributors().isEmpty();
        for(int contributor:own.contributors())if(!affectedCells.contains(contributor)){contributorsAllowed=false;break;}
        boolean governed=own.cell()==reachCell&&own.ratio()<1&&contributorsAllowed
                &&sourceSurface==own.surfaceY();
        return new Column(reachCell,x,z,sample.top(model.config.seaLevel())+1,actualSurface,sourceSurface,reachSurface,
                own.cell(),own.ratio(),projection,RiverNetwork.parameter(projection),own.contributors(),
                exclusion(model,reachCell),governed,lake,sea);
    }

    private static int sourceSurface(PlanetModel.Sample sample) {
        int water=actualSurface(sample);
        if(water==NO_SURFACE||!Double.isFinite(sample.riverWater()))return NO_SURFACE;
        int river=(int)Math.floor(sample.riverWater())+1;
        return water==river?water:NO_SURFACE;
    }

    private static int actualSurface(PlanetModel.Sample sample) {
        return Double.isFinite(sample.water())?(int)Math.floor(sample.water())+1:NO_SURFACE;
    }

    /** Replays the sampler's exact nearest-reach selection and records every core tie that can alter its water plane. */
    static Owner owner(PlanetModel model,int blockX,int blockZ) {
        var grid=model.grid;var river=model.rivers;var facePoint=grid.facePoint(blockX,blockZ);
        int face=facePoint.face();double gx=(facePoint.u()+1)*grid.n*.5-.5,gz=(facePoint.v()+1)*grid.n*.5-.5;
        var span=model.channels.legacyCandidates(face,(int)Math.round(gx),(int)Math.round(gz));// RR-1 header: the sampler's own candidate list
        int owner=-1;double nearest=Double.POSITIVE_INFINITY;
        long ownerProjection=0;
        var candidates=new ArrayList<OwnerCandidate>(Math.max(8,span.size()));
        var ties=new ArrayList<OwnerCandidate>(8);
        for(int k=span.from();k<span.to();k++) {
            int from=span.cells()[k];
            long projection=river.project(from,gx,gz);double t=river.fallParameter(from,projection);
            double distance=Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
            double width=river.channelWidth(from,t,distance);
            double section=river.sectionRatio(from,gx,gz);
            boolean migrated=Double.isFinite(section)&&section>=0;
            double effective=migrated?river.sampledEnvelope(from,t,width):river.effectiveWidth(from,width);
            double mouthTip=river.mouthTip(from,projection,gx,gz,effective);
            effective*=mouthTip;
            if(!(effective>0))continue;
            double ratio=migrated?section/mouthTip:distance/effective;
            int existing=-1;
            for(int i=0;i<candidates.size();i++)if(candidates.get(i).cell()==from){existing=i;break;}
            if(existing<0)candidates.add(new OwnerCandidate(from,ratio,projection));
            else if(ratio<candidates.get(existing).ratio())candidates.set(existing,new OwnerCandidate(from,ratio,projection));
            if(ratio<1+ChannelSurface.BAND&&ties.size()<8)ties.add(new OwnerCandidate(from,ratio,projection));
            if(ratio<nearest){nearest=ratio;owner=from;ownerProjection=projection;}
        }
        if(owner<0)return new Owner(-1,Double.POSITIVE_INFINITY,0,NO_SURFACE,List.of());
        double nearGrade=Math.floor(river.gradeAt(owner,ownerProjection,gx,gz));
        double pull=0,weights=0;
        var contributors=new ArrayList<Integer>();contributors.add(owner);
        for(var candidate:ties)if(candidate.cell()!=owner) {
            double weight=ChannelSurface.weight(nearest,candidate.ratio());
            if(weight<=0)continue;
            if(!contributors.contains(candidate.cell()))contributors.add(candidate.cell());
            double other=Math.floor(river.gradeAt(candidate.cell(),candidate.projection(),gx,gz));
            pull+=weight*(other-nearGrade);weights+=weight;
        }
        contributors.sort(Integer::compareTo);
        int surface=(int)Math.floor(nearGrade+(weights>0?Math.round(pull/(1+weights)):0))+1;
        return new Owner(owner,nearest,ownerProjection,surface,contributors);
    }

    public List<Analysis> analyses() {return analyses;}
    public List<Section> sections() {return sections;}
    public List<KarstRiverStages.Reach> stageInputs() {return sections.stream().map(Section::stageInput).toList();}
    public Column column(int reachCell,int x,int z) {
        for(var analysis:analyses)if(analysis.accepted()&&analysis.reachCells().contains(reachCell))
            return column(model,reachCell,x,z,analysis.reachCells());
        return column(model,reachCell,x,z,List.of(reachCell));
    }
}
