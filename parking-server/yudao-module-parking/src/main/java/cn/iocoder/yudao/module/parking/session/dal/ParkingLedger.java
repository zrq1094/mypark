package cn.iocoder.yudao.module.parking.session.dal;

import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

@Repository
public class ParkingLedger {
    private static final String RULE_FIELDS = """
            SELECT id AS version,free_seconds,deduct_free,first_hour_cents,later_hour_cents,max_cents,grace_seconds,billing_mode,rate_json,billing_zone
              FROM park_fee_rule_version
            """;
    private static final String SESSION_FIELDS = """
            SELECT id,tenant_id,project_id,plate_no,status,vehicle_type,rule_version_id,entry_lane_id,entry_at,
                   exit_lane_id,exit_device_id,command_id,last_event_id,monthly_overflow
              FROM park_session
            """;
    private static final String ORDER_FIELDS = """
            SELECT id,tenant_id,project_id,session_id,plate_no,rule_version_id,status,original_cents,discount_cents,
                   due_cents,paid_cents,calculated_at,paid_at
              FROM park_order
            """;
    private final JdbcClient jdbc;

    public ParkingLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Integer> lockProject(long tenant, long project) {
        return jdbc.sql("SELECT capacity FROM park_project WHERE tenant_id=:tenant AND id=:project AND enabled=1 AND deleted=0 FOR UPDATE")
                .params(scope(tenant, project)).query(Integer.class).optional();
    }

    public record Scan(long id,long tenantId,long projectId,long deviceId,long laneId,String direction,
                       String scanSerial,LocalDateTime occurredAt,String scanOwner,String plateNo,String scanDecision) {}

    public boolean offerScan(DeviceEvent event,String token) {
        var d=event.device();
        return jdbc.sql("""
                UPDATE park_recognition SET scan_token=?,scan_serial=?
                WHERE tenant_id=? AND project_id=? AND device_id=? AND lane_id=? AND event_id=?
                  AND recognition_status='NO_PLATE' AND historical=0 AND scan_token IS NULL
                """).params(token,d.deviceSn(),d.tenantId(),d.projectId(),d.id(),d.laneId(),event.eventId()).update()==1;
    }

    public Optional<Scan> scan(String token,boolean lock) {
        return jdbc.sql("""
                SELECT id,tenant_id,project_id,device_id,lane_id,direction,scan_serial,occurred_at,
                       scan_owner,plate_no,scan_decision FROM park_recognition WHERE scan_token=?
                """ + (lock ? " FOR UPDATE" : "")).param(token).query(Scan.class).optional();
    }

    public boolean latestScan(Scan scan) {
        return jdbc.sql("""
                SELECT id FROM park_recognition WHERE tenant_id=? AND project_id=? AND device_id=?
                  AND lane_id=? AND historical=0 ORDER BY id DESC LIMIT 1 FOR UPDATE
                """).params(scan.tenantId(),scan.projectId(),scan.deviceId(),scan.laneId())
                .query(Long.class).optional().orElse(-1L)==scan.id();
    }

    public java.util.List<String> boundVehicles(Scan scan,String owner) {
        return boundVehicles(scan.tenantId(),scan.projectId(),owner);
    }

    public java.util.List<String> boundVehicles(long tenant,long project,String owner) {
        return jdbc.sql("""
                SELECT DISTINCT r.issued_plate FROM park_recognition r JOIN park_session s
                  ON s.tenant_id=r.tenant_id AND s.project_id=r.project_id AND s.active_plate=r.issued_plate
                WHERE r.tenant_id=? AND r.project_id=? AND r.scan_owner=? AND r.direction='ENTRY'
                LIMIT 2
                """).params(tenant,project,owner).query(String.class).list();
    }

    public record ScanLane(long tenantId,long projectId,long laneId) {}
    public Optional<ScanLane> exitLane(String key) {
        return jdbc.sql("""
            SELECT l.tenant_id,l.project_id,l.id AS lane_id FROM park_lane l
            JOIN park_area a ON a.id=l.area_id AND a.tenant_id=l.tenant_id AND a.project_id=l.project_id
            WHERE l.scan_key=? AND l.direction='EXIT' AND l.enabled=1 AND l.deleted=0 AND a.enabled=1 AND a.deleted=0
            """).param(key).query(ScanLane.class).optional();
    }

    public record ScanBill(String plateNo,long dueCents,long orderId,String laneName,String timezone,
                           LocalDateTime entryAt,LocalDateTime observedAt) {}
    public Optional<ScanBill> popupBill(long tenant,long project,long lane) {
        // Match the workbench's newest live passage first. Never search back for an older unpaid car.
        return jdbc.sql("""
            SELECT v.plate_no,o.due_cents,o.id AS order_id,l.name AS lane_name,p.timezone,
                   COALESCE(v.inner_entry_at,s.entry_at) AS entry_at,v.occurred_at AS observed_at
            FROM park_lane l
            JOIN park_project p ON p.tenant_id=l.tenant_id AND p.id=l.project_id
            JOIN park_pass_record v ON v.id=(SELECT MAX(x.id) FROM park_pass_record x
                WHERE x.tenant_id=l.tenant_id AND x.project_id=l.project_id AND x.lane_id=l.id AND x.historical=0)
            JOIN park_device d ON d.id=v.device_id AND d.tenant_id=l.tenant_id AND d.project_id=l.project_id
                AND d.lane_id=l.id AND d.position='PRIMARY' AND d.enabled=1 AND d.deleted=0
            JOIN park_session s ON s.tenant_id=l.tenant_id AND s.project_id=l.project_id AND s.id=v.session_id
                AND s.status='PENDING_EXIT' AND s.last_event_id=v.event_id AND s.exit_device_id=d.id
                AND s.exit_lane_id=l.id AND s.plate_no=v.plate_no
            JOIN park_order o ON o.tenant_id=l.tenant_id AND o.project_id=l.project_id AND o.session_id=s.id
                AND o.status='UNPAID' AND o.due_cents>=0 AND o.plate_no=s.plate_no
            WHERE l.tenant_id=? AND l.project_id=? AND l.id=? AND l.direction='EXIT' AND l.enabled=1 AND l.deleted=0
                AND v.direction='EXIT' AND v.decision='PAYMENT_REQUIRED' AND v.popup_timeout_at IS NULL
                AND (l.popup_seconds=0 OR TIMESTAMPDIFF(SECOND,v.occurred_at,?)<l.popup_seconds)
            """).params(tenant,project,lane,utc(Instant.now())).query(ScanBill.class).optional();
    }

    public boolean plateUsed(Scan scan,String plate) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM park_recognition WHERE tenant_id=:t AND project_id=:p AND issued_plate=:n)
                    OR EXISTS(SELECT 1 FROM park_session WHERE tenant_id=:t AND project_id=:p AND plate_no=:n)
                    OR EXISTS(SELECT 1 FROM park_vehicle WHERE tenant_id=:t AND project_id=:p AND plate_no=:n)
                    OR EXISTS(SELECT 1 FROM park_month_access WHERE tenant_id=:t AND project_id=:p AND plate_no=:n)
                """).param("t",scan.tenantId()).param("p",scan.projectId()).param("n",plate).query(Boolean.class).single();
    }

    public record ExitDetails(String laneName,String timezone,LocalDateTime entryAt,LocalDateTime exitAt,
                              LocalDateTime observedAt) {}

    public Optional<ExitDetails> exitDetails(long tenant,long project,long lane,String plate,Scan scan) {
        // A repeated dynamic scan can refer to a session that has already closed.
        String match=scan==null ? "s.active_plate=:plate" : """
                s.id=(SELECT v.session_id FROM park_pass_record v
                      WHERE v.tenant_id=:tenant AND v.project_id=:project AND v.lane_id=:lane
                        AND v.device_id=:device AND v.event_id=:event AND v.direction='EXIT' AND v.plate_no=:plate)
                """;
        var query=jdbc.sql("""
                SELECT l.name AS lane_name,p.timezone,COALESCE(e.inner_entry_at,s.entry_at) AS entry_at,s.exit_at,e.occurred_at AS observed_at
                FROM park_lane l
                JOIN park_project p ON p.tenant_id=l.tenant_id AND p.id=l.project_id
                LEFT JOIN park_session s ON s.tenant_id=l.tenant_id AND s.project_id=l.project_id
                  AND s.plate_no=:plate AND
                """ + match + """
                
                LEFT JOIN park_pass_record e ON e.tenant_id=s.tenant_id AND e.project_id=s.project_id
                  AND e.session_id=s.id AND e.device_id=s.exit_device_id AND e.event_id=s.last_event_id
                  AND e.lane_id=l.id AND e.direction='EXIT' AND s.status='PENDING_EXIT'
                WHERE l.tenant_id=:tenant AND l.project_id=:project AND l.id=:lane
                """).param("tenant",tenant).param("project",project).param("lane",lane).param("plate",plate);
        if (scan!=null) query.param("device",scan.deviceId()).param("event","scan-"+scan.id());
        return query.query(ExitDetails.class).optional();
    }

    public record EntryDetails(String laneName, LocalDateTime scanBoundAt, String timezone) {}

    public Optional<EntryDetails> entryDetails(Scan scan) {
        return jdbc.sql("""
                SELECT l.name AS lane_name,r.scan_bound_at,p.timezone
                FROM park_recognition r
                JOIN park_project p ON p.tenant_id=r.tenant_id AND p.id=r.project_id
                JOIN park_lane l ON l.tenant_id=r.tenant_id AND l.project_id=r.project_id AND l.id=r.lane_id
                WHERE r.tenant_id=? AND r.project_id=? AND r.id=? AND r.direction='ENTRY'
                """).params(scan.tenantId(),scan.projectId(),scan.id()).query(EntryDetails.class).optional();
    }

    public void finishScan(Scan scan,String owner,String plate,String decision) {
        int count=jdbc.sql("""
                UPDATE park_recognition SET scan_owner=?,plate_no=?,scan_decision=?,issued_plate=?,scan_bound_at=?
                WHERE id=? AND tenant_id=? AND project_id=? AND scan_owner IS NULL
                """).params(owner,plate,decision,"ENTRY".equals(scan.direction())?plate:null,utc(Instant.now()),
                        scan.id(),scan.tenantId(),scan.projectId()).update();
        if (count!=1) throw new IllegalStateException("Scan already consumed");
        // A scan creates a second passage. Reuse the original camera files without uploading them again.
        jdbc.sql("""
                SELECT p.image_id,p.plate_image_id,p.oss_full_path,p.oss_plate_path
                FROM park_recognition r JOIN park_pass_record p
                  ON p.tenant_id=r.tenant_id AND p.project_id=r.project_id AND p.lane_id=r.lane_id
                  AND p.device_id=r.device_id AND p.event_id=r.event_id AND p.direction=r.direction
                WHERE r.id=? AND r.tenant_id=? AND r.project_id=? AND r.recognition_status='NO_PLATE'
                """).params(scan.id(),scan.tenantId(),scan.projectId()).query(ScanImages.class).optional()
                .ifPresent(pic -> jdbc.sql("""
                    UPDATE park_pass_record SET image_id=COALESCE(image_id,?),plate_image_id=COALESCE(plate_image_id,?),
                      oss_full_path=COALESCE(oss_full_path,?),oss_plate_path=COALESCE(oss_plate_path,?)
                    WHERE tenant_id=? AND project_id=? AND device_id=? AND lane_id=? AND direction=?
                      AND event_id=? AND plate_no=?
                    """).params(pic.imageId(),pic.plateImageId(),pic.ossFullPath(),pic.ossPlatePath(),
                            scan.tenantId(),scan.projectId(),scan.deviceId(),scan.laneId(),scan.direction(),
                            "scan-"+scan.id(),plate).update());
    }

    private record ScanImages(Long imageId,Long plateImageId,String ossFullPath,String ossPlatePath) {
    }

    public record EntryOption(long areaId, String areaName, Long laneId, String laneName) {}

    public java.util.List<EntryOption> entryOptions(long tenant, long project) {
        return jdbc.sql("""
                SELECT a.id AS area_id,a.name AS area_name,l.id AS lane_id,l.name AS lane_name
                FROM park_area a LEFT JOIN park_lane l ON l.tenant_id=a.tenant_id AND l.project_id=a.project_id
                  AND l.area_id=a.id AND l.enabled=1 AND l.deleted=0 AND l.direction='ENTRY'
                WHERE a.tenant_id=? AND a.project_id=? AND a.enabled=1 AND a.deleted=0 AND a.area_kind='OUTER' ORDER BY a.id,l.id
                """).params(tenant,project).query(EntryOption.class).list();
    }

    public boolean cancelUnbilledEntry(Visit visit) {
        return jdbc.sql("""
                UPDATE park_session SET status='CANCELLED',command_id=NULL
                WHERE tenant_id=? AND project_id=? AND id=? AND status IN ('IN_PARK','PENDING_ENTRY')
                  AND NOT EXISTS (SELECT 1 FROM park_order WHERE session_id=? AND tenant_id=? AND project_id=?)
                """).params(visit.tenantId(),visit.projectId(),visit.id(),visit.id(),visit.tenantId(),visit.projectId()).update()==1;
    }

    public boolean paymentPending(long t,long p,long id) {
        return jdbc.sql("""
            SELECT trade_no FROM park_wx_trade WHERE tenant_id=? AND project_id=? AND order_id=?
              AND (status='REVIEW' OR (status='CREATED' AND expires_at>?)) LIMIT 1 FOR UPDATE
            """).params(t,p,id,utc(Instant.now())).query(String.class).optional().isPresent();
    }

    public void requireNoTrade(long t,long p,long id) {
        if (paymentPending(t,p,id)) throw cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors.invalid("扫码支付处理中或待复核，请先核对支付结果");
    }

    public boolean reserved(long t,long p,long id) {
        return jdbc.sql("SELECT id FROM park_coupon_record WHERE tenant_id=? AND project_id=? AND active_order=? AND state='RESERVED' FOR UPDATE")
                .params(t,p,id).query(Long.class).optional().isPresent();
    }

    public void finishCoupon(long t,long p,long id,boolean paid) {
        jdbc.sql("""
            UPDATE park_coupon_record SET state=?,finished_at=?,active_order=?,active_coupon=CASE WHEN ? THEN coupon_id ELSE NULL END
            WHERE tenant_id=? AND project_id=? AND active_order=? AND state='RESERVED'
            """).params(paid?"USED":"RELEASED",utc(Instant.now()),paid?id:null,paid,t,p,id).update();
    }

    public boolean supersedeEntry(Visit visit) {
        orderByVisit(visit).filter(o->"UNPAID".equals(o.status())).ifPresent(o->{
            requireNoTrade(o.tenantId(),o.projectId(),o.id());
            finishCoupon(o.tenantId(),o.projectId(),o.id(),false);
        });
        // Keep paid orders and payment history attached to the previous visit.
        jdbc.sql("""
                UPDATE park_order SET status='CANCELLED',due_cents=0
                WHERE tenant_id=? AND project_id=? AND session_id=? AND status='UNPAID'
                """).params(visit.tenantId(),visit.projectId(),visit.id()).update();
        return jdbc.sql("""
                UPDATE park_session SET status='CANCELLED',command_id=NULL
                WHERE tenant_id=? AND project_id=? AND id=? AND status IN ('IN_PARK','PENDING_ENTRY','PENDING_EXIT')
                """).params(visit.tenantId(),visit.projectId(),visit.id()).update()==1;
    }

    public boolean conflictsWithEntry(long tenant, long project, String plate, Instant at) {
        return jdbc.sql("""
                SELECT occurred_at>=? AS conflict FROM park_pass_record
                WHERE tenant_id=? AND project_id=? AND plate_no=? AND direction='EXIT'
                  AND COALESCE(decision,'')<>'CHARGE_CANCELLED' AND (event_type<>'PASSAGE_CONFIRMED' OR decision IN ('VEHICLE_ENTERED','VEHICLE_EXITED'))
                  AND NOT (direction='EXIT' AND session_id IS NULL AND occurred_at>=?
                           AND decision IN ('RECOGNIZED_ONLY','NO_CHARGE'))
                ORDER BY occurred_at DESC,id DESC LIMIT 1 FOR UPDATE
                """).params(utc(at),tenant,project,plate,utc(at)).query(Boolean.class).optional().orElse(false);
    }

    public long addEntry(long tenant, long project, long area, Long lane, String plate, Instant at,
                         String type, Long version, boolean overflow, long operator, String remark) {
        String event = "entry-" + java.util.UUID.randomUUID();
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO park_session(tenant_id,project_id,plate_no,status,vehicle_type,rule_version_id,
                    entry_lane_id,entry_at,last_event_id,monthly_overflow)
                VALUES (?,?,?,'IN_PARK',?,?,?,?,?,?)
                """).params(tenant,project,plate,type,version,lane,utc(at),event,overflow).update(key,"id");
        long id = key.getKey().longValue();
        jdbc.sql("""
                INSERT INTO park_pass_record(tenant_id,project_id,lane_id,session_id,event_id,event_type,direction,
                    plate_no,vehicle_type,historical,decision,occurred_at,manual_area_id,manual_operator_id,manual_remark)
                VALUES (?,?,?,?,?,'MANUAL_ENTRY','ENTRY',?,?,1,'VEHICLE_ENTERED',?,?,?,?)
                """).params(tenant,project,lane,id,event,plate,type,utc(at),area,operator,remark).update();
        return id;
    }

    public int remainingSpaces(long tenant, long project, long capacity) {
        return Math.toIntExact(Math.max(0, capacity - reservedSpaces(tenant, project)));
    }

    public ProjectSettingsService.Settings settings(long tenant,long project) {
        return ProjectSettingsService.read(jdbc,tenant,project);
    }

    // Keep the original stay available for billing even when it stops consuming capacity.
    private LocalDateTime occupiedSince(long tenant,long project) {
        int days=jdbc.sql("SELECT release_days FROM park_project WHERE tenant_id=? AND id=?")
                .params(tenant,project).query(Integer.class).single();
        return days==0 ? LocalDateTime.of(1000,1,1,0,0) : LocalDateTime.now(ZoneOffset.UTC).minusDays(days);
    }

    public boolean repeated(DeviceEvent event,String plate) {
        var device=event.device();
        var config=settings(device.tenantId(),device.projectId());
        var at=event.occurredAt();
        return jdbc.sql("""
                SELECT 1 FROM park_pass_record WHERE tenant_id=? AND project_id=? AND plate_no=?
                  AND historical=0 AND event_type='PLATE_RECOGNITION'
                  AND (? OR decision<>'RECOGNIZED_ONLY')
                  AND occurred_at>? AND occurred_at<=?
                  AND ((lane_id=? AND occurred_at>?) OR (lane_id<>? AND occurred_at>?))
                LIMIT 1 FOR UPDATE
                """).params(device.tenantId(),device.projectId(),plate,event.observationOnly(),
                    utc(at.minusSeconds(Math.max(config.sameSeconds(),config.otherSeconds()))),utc(at),
                    device.laneId(),utc(at.minusSeconds(config.sameSeconds())),
                    device.laneId(),utc(at.minusSeconds(config.otherSeconds()))).query(Integer.class).optional().isPresent();
    }

    public long reservedSpaces(long tenant, long project) {
        return jdbc.sql("SELECT COUNT(*) FROM park_session WHERE tenant_id=:tenant AND project_id=:project AND active_plate IS NOT NULL AND entry_at>=:since")
                .params(scope(tenant, project)).param("since",occupiedSince(tenant,project)).query(Long.class).single();
    }

    public Optional<Visit> active(long tenant, long project, String plate) {
        return jdbc.sql(SESSION_FIELDS + " WHERE tenant_id=:tenant AND project_id=:project AND active_plate=:plate FOR UPDATE")
                .params(scope(tenant, project)).param("plate", plate).query(Visit.class).optional();
    }

    public Optional<Visit> visit(long tenant, long project, long id) {
        return jdbc.sql(SESSION_FIELDS + " WHERE tenant_id=:tenant AND project_id=:project AND id=:id")
                .params(scope(tenant, project)).param("id", id).query(Visit.class).optional();
    }

    public String vehicleType(long tenant, long project, String plate, Instant at) {
        var params = scope(tenant, project);
        if (jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM park_blacklist WHERE tenant_id=:tenant AND project_id=:project
                                AND plate_no=:plate AND enabled=1)
                    OR EXISTS(SELECT 1 FROM park_vehicle WHERE tenant_id=:tenant AND project_id=:project AND
                               plate_no=:plate AND enabled=1 AND vehicle_type='BLACKLIST')
                """).params(params).param("plate", plate).query(Boolean.class).single()) {
            return "BLACKLIST";
        }
        if (jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM park_vehicle WHERE tenant_id=:tenant AND project_id=:project AND plate_no=:plate
                                AND enabled=1 AND vehicle_type IN ('FREE','VIP'))
                    OR EXISTS(SELECT 1 FROM park_vehicle_auth WHERE tenant_id=:tenant AND project_id=:project AND plate_no=:plate
                                AND enabled=1 AND authorization_type='FREE' AND starts_at<=:time AND ends_at>:time)
                """).params(params).param("plate", plate).param("time", utc(at)).query(Boolean.class).single()) {
            return "FREE";
        }
        if (jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM park_month_access WHERE tenant_id=:tenant AND project_id=:project AND plate_no=:plate
                                AND enabled=1 AND starts_at<=:time AND ends_at>:time)
                """).params(params).param("plate", plate).param("time", utc(at)).query(Boolean.class).single()) {
            return "MONTHLY";
        }
        return "TEMPORARY";
    }

    // Called under the project lock. Locking reads see other committed entries even
    // when the device inbox transaction established a snapshot before taking that lock.
    public boolean restrictedArea(long tenant,long project,String plate,Instant at,Long area,Long lane) {
        var ids = jdbc.sql("""
                SELECT COALESCE(c.area_ids,'') FROM park_month_card c JOIN park_month_plate p
                  ON p.tenant_id=c.tenant_id AND p.project_id=c.project_id AND p.card_id=c.id
                WHERE c.tenant_id=? AND c.project_id=? AND p.plate_no=? AND c.deleted=0 AND c.enabled=1
                  AND c.starts_at<=? AND c.ends_at>? ORDER BY c.ends_at DESC,c.id DESC LIMIT 1 FOR UPDATE
                """).params(tenant,project,plate,utc(at),utc(at)).query(String.class).optional();
        return ids.isEmpty() || !allowsArea(jdbc,tenant,project,ids.get(),area,lane);
    }

    public static boolean allowsArea(JdbcClient db,long tenant,long project,String ids,Long area,Long lane) {
        if (ids==null || ids.isEmpty()) return true;
        if (area==null) area=db.sql("SELECT area_id FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0")
                .params(tenant,project,lane).query(Long.class).optional().orElse(null);
        return area!=null && java.util.Arrays.asList(ids.split(",")).contains(area.toString())
                && db.sql("SELECT id FROM park_area WHERE tenant_id=? AND project_id=? AND id=? AND enabled=1 AND deleted=0")
                .params(tenant,project,area).query(Long.class).optional().isPresent();
    }

    public boolean monthlyFull(long tenant, long project, String plate, Instant at) {
        return monthlyCard(tenant,project,plate,at).map(c -> occupied(tenant,project,c.id()) >= c.spaceCount()).orElse(true);
    }

    private Optional<MonthlyCard> monthlyCard(long tenant,long project,String plate,Instant at) {
        return jdbc.sql("""
                SELECT c.id,c.space_count FROM park_month_card c JOIN park_month_plate p
                  ON p.tenant_id=c.tenant_id AND p.project_id=c.project_id AND p.card_id=c.id
                WHERE c.tenant_id=? AND c.project_id=? AND p.plate_no=? AND c.deleted=0 AND c.enabled=1
                  AND c.starts_at<=? AND c.ends_at>? ORDER BY c.ends_at DESC,c.id DESC LIMIT 1 FOR UPDATE
                """).params(tenant,project,plate,utc(at),utc(at)).query(MonthlyCard.class).optional();
    }

    private int occupied(long tenant,long project,long card) {
        // active_plate includes pending entry and pending exit. Exit-only sessions have no entry_at.
        var occupied = jdbc.sql("""
                SELECT s.id FROM park_month_plate p JOIN park_session s
                  ON s.tenant_id=p.tenant_id AND s.project_id=p.project_id AND s.active_plate=p.plate_no
                WHERE p.tenant_id=? AND p.project_id=? AND p.card_id=? AND s.entry_at>=?
                  AND ((s.vehicle_type='MONTHLY' AND s.monthly_overflow=0) OR s.promoted_at IS NOT NULL) FOR UPDATE
                """).params(tenant,project,card,occupiedSince(tenant,project)).query(Long.class).list();
        return occupied.size();
    }

    public void queueSmart(long tenant,long project,String plate,Instant at,long id) {
        var card=monthlyCard(tenant,project,plate,at).orElseThrow();
        jdbc.sql("UPDATE park_session SET smart_card_id=? WHERE tenant_id=? AND project_id=? AND id=? AND monthly_overflow=1")
                .params(card.id(),tenant,project,id).update();
    }

    private record Waiting(long id,String plateNo,long smartCardId) {}

    // Under the project lock. A promoted stay keeps its temporary tariff for the elapsed part.
    public void promoteWaiting(long tenant,long project,Instant at) {
        var waiting=jdbc.sql("""
                SELECT id,plate_no,smart_card_id FROM park_session
                WHERE tenant_id=? AND project_id=? AND smart_card_id IS NOT NULL AND promoted_at IS NULL
                  AND active_plate IS NOT NULL AND entry_at>=?
                ORDER BY entry_at,id FOR UPDATE
                """).params(tenant,project,occupiedSince(tenant,project)).query(Waiting.class).list();
        var remaining=new java.util.HashMap<Long,Integer>();
        for (var w:waiting) {
            var card=monthlyCard(tenant,project,w.plateNo(),at);
            if (card.isEmpty() || card.get().id()!=w.smartCardId()) continue;
            int free=remaining.computeIfAbsent(w.smartCardId(),id -> card.get().spaceCount()-occupied(tenant,project,id));
            if (free<=0) continue;
            jdbc.sql("UPDATE park_session SET promoted_at=? WHERE tenant_id=? AND project_id=? AND id=? AND promoted_at IS NULL")
                    .params(utc(at),tenant,project,w.id()).update();
            remaining.put(w.smartCardId(),free-1);
        }
    }

    public Optional<Instant> promotedAt(Visit visit) {
        return jdbc.sql("""
                SELECT promoted_at FROM park_session WHERE tenant_id=? AND project_id=? AND id=?
                  AND promoted_at IS NOT NULL FOR UPDATE
                """).params(visit.tenantId(),visit.projectId(),visit.id()).query(LocalDateTime.class)
                .optional().map(t -> t.toInstant(ZoneOffset.UTC));
    }

    public void promoteOnReply(DeviceEvent event) {
        var d=event.device();
        var time=jdbc.sql("""
                SELECT replied_at FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                  AND command_id=? AND replied_at IS NOT NULL FOR UPDATE
                """).params(d.tenantId(),d.projectId(),d.id(),event.eventId()).query(LocalDateTime.class).single();
        promoteWaiting(d.tenantId(),d.projectId(),time.toInstant(ZoneOffset.UTC));
    }

    private record MonthlyCard(long id, int spaceCount) {}

    public Optional<Instant> lastExpiry(long tenant, long project, String plate, Instant at) {
        return jdbc.sql("""
                SELECT ends_at FROM park_month_access WHERE tenant_id=? AND project_id=? AND plate_no=?
                  AND enabled=1 AND ends_at<=? ORDER BY ends_at DESC LIMIT 1
                """).params(tenant,project,plate,utc(at)).query(LocalDateTime.class).optional()
                .map(time -> time.toInstant(ZoneOffset.UTC));
    }

    public Optional<FeeRule> vehicleRule(long tenant, long project, String plate, String type, Instant at) {
        String category = "TEMPORARY".equals(type) && lastExpiry(tenant,project,plate,at).isPresent()
                ? "MONTHLY" : type;
        return linkedRule(tenant,project,plate,category,at);
    }

    public Optional<FeeRule> overflowRule(long tenant, long project, Instant at) {
        // Ignore plate-specific bindings and expired monthly cards for this stay.
        return linkedRule(tenant,project,null,"TEMPORARY",at);
    }

    private Optional<FeeRule> linkedRule(long tenant, long project, String plate, String category, Instant at) {
        var link = jdbc.sql("""
                SELECT b.rule_id FROM park_vehicle_type_fee b
                 WHERE b.tenant_id=? AND b.project_id=? AND b.vehicle_type_id=COALESCE(
                    (SELECT m.vehicle_type_id FROM park_month_access m
                      WHERE m.tenant_id=? AND m.project_id=? AND m.plate_no=? AND m.enabled=1
                        AND ?='MONTHLY' AND m.starts_at<=? ORDER BY m.ends_at DESC,m.id DESC LIMIT 1),
                    (SELECT v.vehicle_type_id FROM park_vehicle v
                      WHERE v.tenant_id=? AND v.project_id=? AND v.plate_no=? AND v.enabled=1 LIMIT 1),
                    (SELECT t.id FROM park_vehicle_type t
                      WHERE t.tenant_id=? AND t.category=? AND t.deleted=0 ORDER BY t.id LIMIT 1))
                """).params(tenant,project,tenant,project,plate,category,utc(at),tenant,project,plate,tenant,category).query(Long.class).optional();
        if (link.isEmpty()) return currentRule(tenant,project,at);
        return effectiveRule(tenant,project,link.get(),at);
    }

    public Optional<FeeRule> effectiveRule(long tenant,long project,long rule,Instant at) {
        return jdbc.sql(RULE_FIELDS + """
                WHERE tenant_id=:tenant AND project_id=:project AND effective_at<=:time AND rule_id=:rule
                  AND rule_id IN (SELECT id FROM park_fee_rule WHERE tenant_id=:tenant AND project_id=:project AND enabled=1)
                ORDER BY effective_at DESC,id DESC LIMIT 1
                """).params(scope(tenant,project)).param("time",utc(at)).param("rule",rule).query(FeeRule.class).optional();
    }

    public Optional<FeeRule> currentRule(long tenant, long project, Instant time) {
        return jdbc.sql(RULE_FIELDS + """
                WHERE tenant_id=:tenant AND project_id=:project AND effective_at<=:time
                  AND rule_id IN (SELECT id FROM park_fee_rule WHERE tenant_id=:tenant AND project_id=:project AND enabled=1)
                ORDER BY effective_at DESC,id DESC LIMIT 1
                """).params(scope(tenant, project)).param("time", utc(time)).query(FeeRule.class).optional();
    }

    public Optional<FeeRule> rule(long tenant, long project, long version) {
        return jdbc.sql(RULE_FIELDS + " WHERE tenant_id=:tenant AND project_id=:project AND id=:id")
                .params(scope(tenant, project)).param("id", version).query(FeeRule.class).optional();
    }

    public long begin(DeviceEvent event, String plate, String type, Long rule, String command, boolean overflow) {
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO park_session(tenant_id,project_id,plate_no,status,vehicle_type,rule_version_id,
                   entry_lane_id,entry_at,command_id,last_event_id,monthly_overflow)
                VALUES (:tenant,:project,:plate,'PENDING_ENTRY',:type,:rule,:lane,:at,:command,:event,:overflow)
                """).params(scope(event.device().tenantId(), event.device().projectId()))
                .param("plate", plate).param("type", type).param("rule", rule).param("lane", event.device().laneId())
                .param("at", utc(event.occurredAt())).param("command", command).param("event", event.eventId()).param("overflow", overflow)
                .update(key, "id");
        return key.getKey().longValue();
    }

    public Optional<Instant> recentExit(long tenant, long project, String plate, Instant at, int minutes) {
        return jdbc.sql("""
                SELECT occurred_at FROM park_pass_record WHERE tenant_id=? AND project_id=? AND plate_no=?
                  AND decision='VEHICLE_EXITED' AND direction='EXIT' AND historical=0
                  AND occurred_at>=? AND occurred_at<? ORDER BY occurred_at DESC LIMIT 1
                """).params(tenant, project, plate, utc(at.minusSeconds(minutes * 60L)), utc(at))
                .query(LocalDateTime.class).optional().map(time -> time.toInstant(ZoneOffset.UTC));
    }

    public Visit exitOnly(DeviceEvent event, String plate, String type, Long version, Instant basis) {
        var device = event.device();
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO park_session(tenant_id,project_id,plate_no,status,vehicle_type,rule_version_id,
                   billing_start_at,exit_lane_id,exit_device_id,last_event_id)
                VALUES (?,?,?,'PENDING_EXIT',?,?,?,?,?,?)
                """).params(device.tenantId(),device.projectId(),plate,type,version,basis == null ? null : utc(basis),
                        device.laneId(),device.id(),event.eventId()).update(key,"id");
        return visit(device.tenantId(),device.projectId(),key.getKey().longValue()).orElseThrow();
    }

    public Optional<Long> innerArea(long tenant,long project,long lane) {
        return jdbc.sql("""
                SELECT a.id FROM park_lane l JOIN park_area a ON a.tenant_id=l.tenant_id
                  AND a.project_id=l.project_id AND a.id=l.area_id
                WHERE l.tenant_id=? AND l.project_id=? AND l.id=? AND a.area_kind='INNER'
                """).params(tenant,project,lane).query(Long.class).optional();
    }

    public record InnerPlan(Long ruleId,boolean collectHere) {}
    public InnerPlan innerPlan(long tenant,long project) {
        return jdbc.sql("SELECT inner_rule_id AS rule_id,inner_collect_here AS collect_here FROM park_project WHERE tenant_id=? AND id=?")
                .params(tenant,project).query(InnerPlan.class).single();
    }

    public record Stay(long id,long areaId,Long ruleVersionId,boolean collectHere,
                       LocalDateTime entryAt,LocalDateTime exitAt,long priorCredit,long settledCents) {}

    public java.util.List<Stay> stays(Visit visit) {
        return jdbc.sql("""
                SELECT id,area_id,rule_version_id,collect_here,entry_at,exit_at,prior_credit,settled_cents FROM park_inner_stay
                WHERE tenant_id=? AND project_id=? AND session_id=? AND (entry_at IS NOT NULL OR pending_until>?)
                ORDER BY id
                """).params(visit.tenantId(),visit.projectId(),visit.id(),utc(Instant.now())).query(Stay.class).list();
    }

    public void startInner(Visit visit,long area,Long version,boolean collectHere,String command,long passage,long priorCredit) {
        jdbc.sql("""
                INSERT INTO park_inner_stay(tenant_id,project_id,session_id,area_id,rule_version_id,collect_here,
                    entry_pass_id,pending_command,pending_until,prior_credit) VALUES(?,?,?,?,?,?,?,?,?,?)
                """).params(visit.tenantId(),visit.projectId(),visit.id(),area,version,collectHere,passage,command,
                    utc(Instant.now().plusSeconds(30)),priorCredit).update();
        setCommand(visit,command);
    }

    private record InnerConfirmation(long sessionId,long stayId,long passId,LocalDateTime confirmedAt) {}

    // The parent stay keeps its original gate, time, vehicle quota and outer tariff.
    public boolean confirmInner(DeviceEvent event,long area,String command,boolean reply) {
        var d=event.device();
        boolean entry="ENTRY".equals(d.direction());
        var row=jdbc.sql("""
                SELECT s.id AS session_id,i.id AS stay_id,p.id AS pass_id,
                       CASE WHEN :reply THEN c.replied_at ELSE :at END AS confirmed_at
                FROM park_device_command c JOIN park_session s ON s.tenant_id=c.tenant_id AND s.project_id=c.project_id
                    AND s.command_id=c.command_id AND s.plate_no=c.plate_no
                JOIN park_inner_stay i ON i.session_id=s.id AND i.tenant_id=s.tenant_id AND i.project_id=s.project_id
                    AND i.area_id=:area AND i.exit_at IS NULL
                JOIN park_lane l ON l.id=c.lane_id AND l.tenant_id=c.tenant_id AND l.project_id=c.project_id
                JOIN park_pass_record p ON p.session_id=s.id AND p.tenant_id=s.tenant_id AND p.project_id=s.project_id
                    AND p.device_id=c.device_id AND p.lane_id=c.lane_id AND p.event_id=c.event_id AND p.plate_no=c.plate_no
                WHERE c.tenant_id=:tenant AND c.project_id=:project AND c.device_id=:device AND c.lane_id=:lane
                  AND c.command_id=:cmd AND c.status='EXECUTED' AND c.command_type=:kind AND c.simulated=:sim
                  AND l.direction=:direction AND l.enabled=1 AND l.deleted=0 AND p.inner_area_id=:area AND p.historical=0
                  AND (:reply=0 OR (c.replied_at IS NOT NULL AND
                    ((l.direction='ENTRY' AND l.entry_on_open_reply=1) OR (l.direction='EXIT' AND l.exit_on_open_reply=1))))
                  AND ((l.direction='ENTRY' AND s.status='IN_PARK' AND p.decision='PENDING_ENTRY'
                        AND i.entry_pass_id=p.id AND i.pending_command=c.command_id AND i.entry_at IS NULL AND i.pending_until>:now)
                    OR (l.direction='EXIT' AND s.status='PENDING_EXIT' AND s.exit_lane_id=l.id AND s.exit_device_id=c.device_id
                        AND i.entry_at IS NOT NULL AND p.decision IN ('PENDING_EXIT','PAYMENT_REQUIRED')
                        AND NOT EXISTS (SELECT 1 FROM park_order o WHERE o.tenant_id=s.tenant_id AND o.project_id=s.project_id
                            AND o.session_id=s.id AND o.due_cents>0)))
                FOR UPDATE
                """).params(scope(d.tenantId(),d.projectId())).param("area",area).param("cmd",command)
                .param("device",d.id()).param("lane",d.laneId()).param("direction",d.direction())
                .param("kind",d.simulator()?"OPEN_GATE":d.brand()+"_OPEN").param("sim",d.simulator()?1:0)
                .param("reply",reply?1:0).param("at",utc(event.occurredAt())).param("now",utc(Instant.now()))
                .query(InnerConfirmation.class).optional().orElse(null);
        if (row==null) return false;
        long tenant=d.tenantId(),project=d.projectId();
        if (entry) {
            jdbc.sql("UPDATE park_inner_stay SET entry_at=?,pending_command=NULL,pending_until=NULL WHERE tenant_id=? AND project_id=? AND id=?")
                    .params(row.confirmedAt(),tenant,project,row.stayId()).update();
        } else {
            var visit=visit(tenant,project,row.sessionId()).orElseThrow();
            var stays=stays(visit);
            var current=stays.getLast();
            if (current.id()!=row.stayId() || row.confirmedAt().isBefore(current.entryAt())) return false;
            long settled=current.collectHere() ? orderByVisit(visit).map(o->o.paidCents()+o.discountCents()).orElse(0L)
                    -current.priorCredit() : 0;
            jdbc.sql("UPDATE park_inner_stay SET exit_at=?,exit_pass_id=?,settled_cents=?,duration_seconds=? WHERE tenant_id=? AND project_id=? AND id=?")
                    .params(row.confirmedAt(),row.passId(),Math.max(0,settled),
                            java.time.Duration.between(current.entryAt(),row.confirmedAt()).toSeconds(),tenant,project,row.stayId()).update();
        }
        jdbc.sql("""
                UPDATE park_session SET status='IN_PARK',exit_lane_id=NULL,exit_device_id=NULL,command_id=NULL
                WHERE tenant_id=? AND project_id=? AND id=?
                """).params(tenant,project,row.sessionId()).update();
        jdbc.sql("UPDATE park_pass_record SET decision=? WHERE tenant_id=? AND project_id=? AND id=?")
                .params(entry?"INNER_ENTERED":"INNER_EXITED",tenant,project,row.passId()).update();
        return true;
    }

    public void pendingExit(Visit visit, DeviceEvent event, String type, String command) {
        jdbc.sql("""
                UPDATE park_session SET status='PENDING_EXIT',exit_lane_id=:lane,exit_device_id=:device,
                        command_id=:command,last_event_id=:event,vehicle_type=:type
                 WHERE tenant_id=:tenant AND project_id=:project AND id=:id
                """).params(scope(visit.tenantId(), visit.projectId())).param("id", visit.id()).param("type", type)
                .param("lane", event.device().laneId()).param("device", event.device().id())
                .param("command", command).param("event", event.eventId()).update();
    }

    public void setExitCommand(Visit visit, String commandId) {
        setCommand(visit,commandId);
    }

    private void setCommand(Visit visit,String commandId) {
        jdbc.sql("UPDATE park_session SET command_id=:command WHERE tenant_id=:tenant AND project_id=:project AND id=:id")
                .params(scope(visit.tenantId(), visit.projectId())).param("id", visit.id()).param("command", commandId).update();
    }

    // An input event carries no plate or command ID. Never guess between two recent opens.
    public Optional<DeviceEvent> qianyiPassage(DeviceEvent input) {
        var d = input.device();
        if (!"QY".equals(d.brand()) || !d.liveGate() || input.historical()
                || !"ioinput".equals(input.data().path("cmd").asText())
                || input.occurredAt().isBefore(Instant.now().minusSeconds(20))) return Optional.empty();
        var matches = jdbc.sql("""
                SELECT c.command_id,c.plate_no,c.status FROM park_device_command c
                JOIN park_camera_lane_control g ON g.tenant_id=c.tenant_id AND g.project_id=c.project_id
                  AND g.lane_id=c.lane_id AND g.device_id=c.device_id AND g.enabled_at<=c.attempted_at
                WHERE c.tenant_id=? AND c.project_id=? AND c.lane_id=? AND c.device_id=? AND g.serial=?
                  AND g.qy_pass_input=? AND g.qy_pass_level=? AND c.command_type='QY_OPEN' AND c.simulated=0
                  AND c.attempted_at>=? AND c.attempted_at<?
                  AND (c.plate_no IS NULL OR EXISTS (SELECT 1 FROM park_session s
                       WHERE s.tenant_id=c.tenant_id AND s.project_id=c.project_id AND s.command_id=c.command_id
                         AND s.plate_no=c.plate_no AND s.status IN ('IN_PARK','PENDING_ENTRY','PENDING_EXIT'))) LIMIT 2
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),d.deviceSn(),
                        input.data().path("ionum").asInt(-1),input.data().path("iostatus").asInt(-1),
                        utc(input.occurredAt().minusSeconds(20)),utc(input.occurredAt().plusSeconds(1)))
                .query((rs,n) -> new String[]{rs.getString(1),rs.getString(2),rs.getString(3)}).list();
        if (matches.size()!=1 || matches.get(0)[1]==null || !"EXECUTED".equals(matches.get(0)[2])) return Optional.empty();
        var data = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("commandId",matches.get(0)[0]).put("plateNo",matches.get(0)[1]);
        return Optional.of(new DeviceEvent(d,input.eventId(),
                cn.iocoder.yudao.module.parkingdevice.core.model.EventType.PASSAGE_CONFIRMED,input.occurredAt(),false,data));
    }

    public boolean commandExecuted(DeviceEvent event, String command) {
        if ("VZ".equals(event.device().brand()) || "QY".equals(event.device().brand())) {
            return event.device().liveGate() && jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM park_device_command
                     WHERE tenant_id=:tenant AND project_id=:project AND lane_id=:lane AND device_id=:device
                       AND command_id=:command AND command_type=:openType AND status='EXECUTED'
                       AND simulated=0 AND plate_no=:plate AND attempted_at<:nextSecond
                       AND expires_at>=:cutoff)
                    """).params(scope(event.device().tenantId(),event.device().projectId()))
                    .param("lane",event.device().laneId()).param("device",event.device().id()).param("command",command)
                    .param("openType",event.device().brand()+"_OPEN")
                    .param("plate",event.plateNo()).param("nextSecond",utc(event.occurredAt().plusSeconds(1)))
                    .param("cutoff",utc(Instant.now().minusSeconds(20))).query(Boolean.class).single();
        }
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM park_device_command
                 WHERE tenant_id=:tenant AND project_id=:project AND lane_id=:lane AND device_id=:device
                   AND command_id=:command AND command_type='OPEN_GATE' AND status='EXECUTED'
                   AND expires_at>=DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 20 SECOND))
                """).params(scope(event.device().tenantId(), event.device().projectId()))
                .param("lane", event.device().laneId()).param("device", event.device().id()).param("command", command)
                .query(Boolean.class).single();
    }

    public void confirm(Visit visit, boolean entrance, Instant time) {
        jdbc.sql("""
                UPDATE park_session SET status=:status,exit_at=:time,command_id=NULL
                 WHERE tenant_id=:tenant AND project_id=:project AND id=:id
                """).params(scope(visit.tenantId(), visit.projectId())).param("id", visit.id())
                .param("status", entrance ? "IN_PARK" : "EXITED")
                .param("time", entrance ? null : utc(time)).update();
    }

    // The command reply and both entry updates commit in the same inbox transaction.
    public boolean confirmEntryOnOpen(DeviceEvent event) {
        var d = event.device();
        return jdbc.sql("""
                UPDATE park_device_command c
                JOIN park_lane l ON l.tenant_id=c.tenant_id AND l.project_id=c.project_id AND l.id=c.lane_id
                JOIN park_session s ON s.tenant_id=c.tenant_id AND s.project_id=c.project_id
                  AND s.entry_lane_id=c.lane_id AND s.command_id=c.command_id AND s.plate_no=c.plate_no
                JOIN park_pass_record p ON p.tenant_id=c.tenant_id AND p.project_id=c.project_id
                  AND p.session_id=s.id AND p.device_id=c.device_id AND p.lane_id=c.lane_id
                  AND p.event_id=c.event_id AND p.plate_no=c.plate_no
                SET s.status='IN_PARK',s.entry_at=c.replied_at,s.command_id=NULL,p.decision='VEHICLE_ENTERED'
                WHERE c.tenant_id=? AND c.project_id=? AND c.lane_id=? AND c.device_id=? AND c.command_id=?
                  AND c.command_type=? AND c.simulated=0 AND c.status='EXECUTED' AND c.replied_at IS NOT NULL
                  AND l.direction='ENTRY' AND l.entry_on_open_reply=1 AND l.enabled=1 AND l.deleted=0
                  AND s.status='PENDING_ENTRY' AND p.direction='ENTRY' AND p.historical=0 AND p.decision='PENDING_ENTRY'
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),event.eventId(),d.brand()+"_OPEN").update()>0;
    }

    public boolean confirmExitOnOpen(DeviceEvent event) {
        var d = event.device();
        return jdbc.sql("""
                UPDATE park_device_command c
                JOIN park_lane l ON l.tenant_id=c.tenant_id AND l.project_id=c.project_id AND l.id=c.lane_id
                JOIN park_session s ON s.tenant_id=c.tenant_id AND s.project_id=c.project_id
                  AND s.exit_lane_id=c.lane_id AND s.exit_device_id=c.device_id AND s.command_id=c.command_id AND s.plate_no=c.plate_no
                JOIN park_pass_record p ON p.tenant_id=c.tenant_id AND p.project_id=c.project_id
                  AND p.session_id=s.id AND p.device_id=c.device_id AND p.lane_id=c.lane_id
                  AND p.event_id=c.event_id AND p.plate_no=c.plate_no
                SET s.status='EXITED',s.exit_at=c.replied_at,s.command_id=NULL,p.decision='VEHICLE_EXITED'
                WHERE c.tenant_id=? AND c.project_id=? AND c.lane_id=? AND c.device_id=? AND c.command_id=?
                  AND c.command_type=? AND c.simulated=0 AND c.status='EXECUTED' AND c.replied_at IS NOT NULL
                  AND l.direction='EXIT' AND l.exit_on_open_reply=1 AND l.enabled=1 AND l.deleted=0
                  AND NOT EXISTS (SELECT 1 FROM park_order o WHERE o.session_id=s.id AND o.tenant_id=s.tenant_id
                                  AND o.project_id=s.project_id AND o.due_cents>0)
                  AND s.status='PENDING_EXIT' AND p.direction='EXIT' AND p.historical=0 AND p.decision='PENDING_EXIT'
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),event.eventId(),d.brand()+"_OPEN").update()>0;
    }

    private record PendingProject(long tenantId,long projectId) {}

    @org.springframework.transaction.annotation.Transactional
    public void expirePending() {
        jdbc.sql("""
                UPDATE park_session s SET status='CANCELLED', command_id=NULL
                 WHERE entry_at IS NULL AND status='PENDING_EXIT' AND updated_at<DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 30 SECOND)
                   AND NOT EXISTS(SELECT 1 FROM park_order o WHERE o.session_id=s.id)
                """).update();
        var projects=jdbc.sql("""
                SELECT DISTINCT tenant_id,project_id FROM park_session
                WHERE status='PENDING_ENTRY' AND updated_at<DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 30 SECOND)
                ORDER BY tenant_id,project_id
                """).query(PendingProject.class).list();
        for (var p:projects) {
            lockProject(p.tenantId(),p.projectId());
            int cancelled=jdbc.sql("""
                    UPDATE park_session SET status='CANCELLED', command_id=NULL
                    WHERE tenant_id=? AND project_id=? AND status='PENDING_ENTRY'
                      AND updated_at<DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 30 SECOND)
                    """).params(p.tenantId(),p.projectId()).update();
            if (cancelled>0) promoteWaiting(p.tenantId(),p.projectId(),Instant.now());
        }
    }

    public long passage(DeviceEvent event, String plate, Long session, String vehicleType, String decision) {
        var inner=innerArea(event.device().tenantId(),event.device().projectId(),event.device().laneId());
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO park_pass_record(tenant_id,project_id,device_id,lane_id,session_id,event_id,event_type,
                                              direction,plate_no,vehicle_type,historical,decision,occurred_at,inner_area_id)
                VALUES (:tenant,:project,:device,:lane,:session,:event,:kind,:direction,:plate,:type,:historical,:decision,:at,:area)
                """).params(scope(event.device().tenantId(), event.device().projectId()))
                .param("device", event.device().id()).param("lane", event.device().laneId()).param("session", session)
                .param("event", event.eventId()).param("kind", event.eventType().name()).param("direction", event.device().direction())
                .param("plate", plate).param("type", vehicleType).param("historical", event.historical())
                .param("area",inner.orElse(null))
                .param("decision", decision).param("at", utc(event.occurredAt())).update(key, "id");
        long passageId = key.getKey().longValue();
        if (inner.isPresent() && session!=null && "EXIT".equals(event.device().direction())) {
            jdbc.sql("""
                    UPDATE park_pass_record p SET inner_entry_at=(
                        SELECT MAX(i.entry_at) FROM park_inner_stay i WHERE i.tenant_id=p.tenant_id
                        AND i.project_id=p.project_id AND i.session_id=p.session_id AND i.area_id=p.inner_area_id
                        AND i.exit_at IS NULL)
                    WHERE p.id=? AND p.tenant_id=? AND p.project_id=? AND p.inner_area_id IS NOT NULL
                    """).params(passageId,event.device().tenantId(),event.device().projectId()).update();
        }
        if ("MANUAL_REQUIRED".equals(decision) && !event.historical() && "ENTRY".equals(event.device().direction())) {
            jdbc.sql("""
                    UPDATE park_pass_record p JOIN park_lane l ON l.tenant_id=p.tenant_id AND l.project_id=p.project_id AND l.id=p.lane_id
                    SET p.entry_deadline=TIMESTAMPADD(SECOND,LEAST(COALESCE(NULLIF(l.popup_seconds,0),25),25),p.occurred_at),
                        p.record_timeout_entry=l.record_timeout_entry
                    WHERE p.id=? AND p.tenant_id=? AND p.project_id=? AND p.event_type='PLATE_RECOGNITION'
                    """).params(passageId,event.device().tenantId(),event.device().projectId()).update();
        }
        return passageId;
    }

    public String decision(DeviceEvent event) {
        var d = event.device();
        return jdbc.sql("""
                SELECT decision FROM park_pass_record
                WHERE tenant_id=? AND project_id=? AND device_id=? AND event_id=?
                """).params(d.tenantId(), d.projectId(), d.id(), event.eventId()).query(String.class).single();
    }

    public void imageError(DeviceEvent event, long passage) {
        jdbc.sql("""
                UPDATE park_pass_record SET decision='IMAGE_INVALID'
                WHERE tenant_id=:tenant AND project_id=:project AND device_id=:device AND id=:id
                """).params(scope(event.device().tenantId(), event.device().projectId()))
                .param("device", event.device().id()).param("id", passage).update();
    }

    public void exception(DeviceEvent event, String plate, Long session, String reason) {
        jdbc.sql("""
                INSERT INTO park_exception(tenant_id,project_id,device_id,lane_id,session_id,event_id,plate_no,reason,occurred_at)
                VALUES (:tenant,:project,:device,:lane,:session,:event,:plate,:reason,:at)
                """).params(scope(event.device().tenantId(), event.device().projectId()))
                .param("device", event.device().id()).param("lane", event.device().laneId()).param("session", session)
                .param("event", event.eventId()).param("plate", plate).param("reason", reason).param("at", utc(event.occurredAt())).update();
    }

    public Optional<Order> orderByVisit(Visit visit) {
        return jdbc.sql(ORDER_FIELDS + " WHERE tenant_id=:tenant AND project_id=:project AND session_id=:session")
                .params(scope(visit.tenantId(), visit.projectId())).param("session", visit.id()).query(Order.class).optional();
    }

    public Optional<Order> orderById(long tenant, long project, long id) {
        return jdbc.sql(ORDER_FIELDS + " WHERE tenant_id=:tenant AND project_id=:project AND id=:id")
                .params(scope(tenant, project)).param("id", id).query(Order.class).optional();
    }

    public void due(Visit visit, FeeRule rule, long original, long discount, long due, Instant at) {
        charge(visit, rule.version(), original, discount, due, at);
    }

    public void charge(Visit visit, Long version, long original, long discount, long due, Instant at) {
        jdbc.sql("""
                INSERT INTO park_order(tenant_id,project_id,session_id,plate_no,rule_version_id,status,
                                       original_cents,discount_cents,due_cents,calculated_at)
                VALUES (:tenant,:project,:session,:plate,:rule,'UNPAID',:original,:discount,:due,:at)
                ON DUPLICATE KEY UPDATE status='UNPAID',rule_version_id=:rule,original_cents=:original,discount_cents=:discount,
                                        due_cents=:due,calculated_at=:at
                """).params(scope(visit.tenantId(), visit.projectId())).param("session", visit.id()).param("plate", visit.plateNo())
                .param("rule", version).param("original", original).param("discount", discount)
                .param("due", due).param("at", utc(at)).update();
    }

    public Optional<PaymentRow> payment(long tenant, String reference) {
        return jdbc.sql("""
                SELECT id,tenant_id,project_id,order_id,amount_cents,transaction_no,simulated
                  FROM park_payment WHERE tenant_id=:tenant AND provider='MOCK' AND transaction_no=:reference
                """).param("tenant", tenant).param("reference", reference).query(PaymentRow.class).optional();
    }

    public long pay(Order order, String reference, long amount, long operator, Instant at) {
        requireNoTrade(order.tenantId(),order.projectId(),order.id());
        finishCoupon(order.tenantId(),order.projectId(),order.id(),true);
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO park_payment(tenant_id,project_id,order_id,provider,transaction_no,amount_cents,status,
                                         simulated,operator_id,paid_at)
                VALUES (:tenant,:project,:order,'MOCK',:reference,:amount,'SUCCESS',1,:operator,:at)
                """).params(scope(order.tenantId(), order.projectId())).param("order", order.id())
                .param("reference", reference).param("amount", amount).param("operator", operator).param("at", utc(at))
                .update(key, "id");
        jdbc.sql("""
                UPDATE park_order SET status='PAID',paid_cents=paid_cents+:amount,due_cents=0,paid_at=:at
                 WHERE tenant_id=:tenant AND project_id=:project AND id=:id
                """).params(scope(order.tenantId(), order.projectId())).param("id", order.id()).param("amount", amount)
                .param("at", utc(at)).update();
        return key.getKey().longValue();
    }

    public static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    private Map<String, Object> scope(long tenant, long project) {
        return Map.of("tenant", tenant, "project", project);
    }

    public record Visit(long id, long tenantId, long projectId, String plateNo, String status, String vehicleType,
                        Long ruleVersionId, Long entryLaneId, LocalDateTime entryAt, Long exitLaneId, Long exitDeviceId,
                        String commandId, String lastEventId, boolean monthlyOverflow) {}

    public record Order(long id, long tenantId, long projectId, long sessionId, String plateNo, Long ruleVersionId,
                        String status, long originalCents, long discountCents, long dueCents, long paidCents,
                        LocalDateTime calculatedAt, LocalDateTime paidAt) {}

    public record PaymentRow(long id, long tenantId, long projectId, long orderId, long amountCents,
                             String transactionNo, boolean simulated) {}
}
