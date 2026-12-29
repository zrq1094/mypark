package cn.iocoder.yudao.module.parking.session.service;

import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.monitor.realtime.ParkingSignal;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
@Slf4j
public class EntryTimeoutService {
    private final JdbcClient db;
    private final ParkingLedger ledger;
    private final LaneGateRules rules;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    record Due(long id,long tenantId,long projectId) {}
    record Entry(long laneId,String plateNo,String eventId,LocalDateTime entryDeadline,boolean recordTimeoutEntry) {}

    @Scheduled(fixedDelay=500)
    public void expire() {
        var due = db.sql("""
                SELECT id,tenant_id,project_id FROM park_pass_record
                WHERE popup_timeout_at IS NULL AND decision='MANUAL_REQUIRED' AND entry_deadline<=UTC_TIMESTAMP(3)
                ORDER BY entry_deadline LIMIT 100
                """).query(Due.class).list();
        for (Due item : due) {
            try {
                transactions.executeWithoutResult(status -> finish(item));
            } catch (RuntimeException e) {
                log.error("Entry timeout failed for passage {}",item.id(),e);
            }
        }
    }

    // Serialize against approval and recognition. Never issue a relay command from a timeout.
    void finish(Due item) {
        long tenant=item.tenantId(), project=item.projectId();
        var capacity=ledger.lockProject(tenant,project);
        int updated=db.sql("""
                UPDATE park_pass_record SET popup_timeout_at=entry_deadline
                WHERE id=? AND tenant_id=? AND project_id=? AND historical=0 AND direction='ENTRY'
                  AND decision='MANUAL_REQUIRED' AND popup_timeout_at IS NULL AND entry_deadline<=UTC_TIMESTAMP(3)
                """).params(item.id(),tenant,project).update();
        if (updated!=1) return;
        var pending=db.sql("""
                SELECT p.lane_id,p.plate_no,p.event_id,p.entry_deadline,p.record_timeout_entry
                FROM park_pass_record p JOIN park_lane l ON l.id=p.lane_id AND l.tenant_id=p.tenant_id AND l.project_id=p.project_id
                JOIN park_device d ON d.id=p.device_id AND d.lane_id=l.id AND d.tenant_id=l.tenant_id AND d.project_id=l.project_id
                WHERE p.id=? AND p.tenant_id=? AND p.project_id=? AND p.session_id IS NULL
                  AND l.direction='ENTRY' AND l.enabled=1 AND l.deleted=0
                  AND d.position='PRIMARY' AND d.enabled=1 AND d.deleted=0
                  AND NOT EXISTS (SELECT 1 FROM park_pass_record n WHERE n.tenant_id=p.tenant_id AND n.project_id=p.project_id
                      AND n.historical=0 AND n.id>p.id AND (n.lane_id=p.lane_id OR n.plate_no=p.plate_no))
                FOR UPDATE
                """).params(item.id(),tenant,project).query(Entry.class).optional();
        boolean entered=capacity.isPresent() && pending.isPresent() && pending.get().recordTimeoutEntry()
                && enter(item,pending.get(),capacity.get());
        events.publishEvent(new ParkingSignal(entered?"VEHICLE_ENTERED":"MANUAL_REQUIRED",tenant,project,
                pending.map(Entry::laneId).orElse(null),false));
    }

    private boolean enter(Due item,Entry e,int capacity) {
        long tenant=item.tenantId(),project=item.projectId(),lane=e.laneId();
        String plate=e.plateNo();
        var at=e.entryDeadline().toInstant(ZoneOffset.UTC);
        if (ledger.active(tenant,project,plate).isPresent() || (ledger.reservedSpaces(tenant,project)>=capacity && !ledger.settings(tenant,project).fullAuto())) return false;
        String type=ledger.vehicleType(tenant,project,plate,at);
        if ("BLACKLIST".equals(type)) return false;
        boolean monthly="MONTHLY".equals(type);
        if (monthly && ledger.restrictedArea(tenant,project,plate,at,null,lane)) return false;
        boolean overflow=monthly && ledger.monthlyFull(tenant,project,plate,at);
        String strategy=overflow ? ledger.settings(tenant,project).overflowMode() : null;
        if ("DENY".equals(strategy)) return false;
        if (overflow) type="TEMPORARY";
        if (rules.resolve(tenant,project,lane,overflow?null:plate,type)!=LaneGateRules.Mode.MANUAL) return false;
        var rule=overflow?ledger.overflowRule(tenant,project,at):ledger.vehicleRule(tenant,project,plate,type,at);
        if ("TEMPORARY".equals(type) && rule.isEmpty()) return false;
        var key=new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO park_session(tenant_id,project_id,plate_no,status,vehicle_type,rule_version_id,
                    entry_lane_id,entry_at,last_event_id,monthly_overflow)
                VALUES (?,?,?,'IN_PARK',?,?,?,?,?,?)
                """).params(tenant,project,plate,type,rule.map(FeeRule::version).orElse(null),lane,
                        e.entryDeadline(),e.eventId(),overflow).update(key,"id");
        if ("SMART".equals(strategy)) ledger.queueSmart(tenant,project,plate,at,key.getKey().longValue());
        db.sql("""
                UPDATE park_pass_record SET decision='VEHICLE_ENTERED',session_id=?,vehicle_type=?
                WHERE id=? AND tenant_id=? AND project_id=?
                """).params(key.getKey().longValue(),type,item.id(),tenant,project).update();
        return true;
    }
}
