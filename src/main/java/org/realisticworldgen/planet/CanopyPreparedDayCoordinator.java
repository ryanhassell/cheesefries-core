package org.realisticworldgen.planet;

import java.util.Optional;

/** Server-thread acceptance barrier for one immutable, already prepared canopy-filtered runoff day. */
public final class CanopyPreparedDayCoordinator {
    public record Snapshot(String sourceId,long modelFingerprint,long stormPolicyId,int precipitationPolicyId,
                           long windPolicyId,long forcingPolicyId,long dayStart,long canopyCursor,int cellCount) {
        public Snapshot {
            if(sourceId==null||sourceId.isBlank()||sourceId.length()>80||dayStart<0
                    ||dayStart%Year.TICKS_A_DAY!=0||canopyCursor!=dayStart||cellCount<1
                    ||cellCount>FullFieldCanopyWater.MAX_CELLS)
                throw new IllegalArgumentException("invalid canopy prepared-day authority snapshot");
        }
    }
    public record Candidate(Snapshot snapshot,long forcingPolicyId,FullFieldCanopyRunoffDay.Prepared prepared) {}
    public record Authorization(Snapshot snapshot,FullFieldCanopyRunoffDay.Prepared prepared) {}

    private Snapshot accepted;private Authorization pending;private long acceptedDay=-1;

    /** Server-thread phase one. This does not advance the accepted cursor; durable installation must happen next. */
    public synchronized Optional<Authorization> authorize(Candidate candidate,Snapshot current) {
        if(candidate==null||current==null||!candidate.snapshot().equals(current)||current.dayStart()<=acceptedDay
                ||accepted!=null&&accepted.equals(current))
            return Optional.empty();
        var prepared=candidate.prepared();var authority=prepared.authority();
        if(prepared.dayStart()!=current.dayStart()||authority.modelFingerprint()!=current.modelFingerprint()
                ||authority.forcingPolicyId()!=candidate.forcingPolicyId()
                ||candidate.forcingPolicyId()!=current.forcingPolicyId()
                ||!authority.sourceId().equals(current.sourceId())||prepared.budgetCount()!=current.cellCount())
            return Optional.empty();
        if(pending!=null&&pending.snapshot().equals(current)&&pending.prepared()==prepared)
            return Optional.of(pending);
        pending=new Authorization(current,prepared);
        return Optional.of(pending);
    }

    /** Server-thread phase two, called only after the matching checkpoint is durably installed. */
    public synchronized void commit(Authorization authorization) {
        if(authorization==null||pending!=authorization)
            throw new IllegalArgumentException("canopy authorization is not pending");
        accepted=pending.snapshot();acceptedDay=accepted.dayStart();pending=null;
    }
}
