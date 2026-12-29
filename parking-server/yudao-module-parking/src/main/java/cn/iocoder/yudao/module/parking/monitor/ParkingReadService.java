package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.module.parking.vehicle.MonthlyFilter;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
public class ParkingReadService {
    private final JdbcClient jdbc;
    private final ProjectAccess access;

    public PageResult<Map<String,Object>> payments(long projectId, PageParam page, String method, String type,
                                                    String plate, Long fromMs, Long toMs) {
        var scope = access.current();
        scope.require(projectId);
        if (fromMs != null && toMs != null && fromMs > toMs) throw CatalogErrors.invalid("付款时间范围不正确");
        // Negative keys distinguish renewals from parking payments with the same ID.
        String source = """
                 FROM (
                   SELECT p.id,p.project_id,p.order_id,p.transaction_no,p.provider,p.amount_cents,p.simulated,p.status,p.paid_at,
                          'TEMPORARY' AS charge_type,o.plate_no
                     FROM park_payment p LEFT JOIN park_order o
                       ON o.id=p.order_id AND o.tenant_id=p.tenant_id AND o.project_id=p.project_id
                    WHERE p.tenant_id=:tenant AND p.project_id=:project
                   UNION ALL
                   SELECT -id,project_id,NULL,CONCAT('MR-',id),payment_method,paid_cents,0,'SUCCESS',created_at,
                          'MONTHLY_RENEWAL',plate_no
                     FROM park_month_renewal WHERE tenant_id=:tenant AND project_id=:project AND paid_cents>0
                 ) receipts WHERE 1=1
                """;
        var params = new java.util.HashMap<String,Object>();
        params.put("tenant",scope.tenantId());
        params.put("project",projectId);
        if (plate != null && !plate.isBlank()) {
            source += " AND LOCATE(UPPER(:plate),UPPER(plate_no))>0";
            params.put("plate",plate.trim());
        }
        if (fromMs != null) {
            source += " AND paid_at>=:start";
            params.put("start",Instant.ofEpochMilli(fromMs).atOffset(ZoneOffset.UTC).toLocalDateTime());
        }
        if (toMs != null) {
            source += " AND paid_at<:end";
            params.put("end",Instant.ofEpochMilli(toMs).atOffset(ZoneOffset.UTC).withNano(0).plusSeconds(1).toLocalDateTime());
        }
        if (method != null) {
            source += " AND provider=:method";
            params.put("method",method);
        }
        if (type != null) {
            source += " AND charge_type=:type";
            params.put("type",type);
        }
        long count = jdbc.sql("SELECT COUNT(*)" + source).params(params).query(Long.class).single();
        var rows = jdbc.sql("""
                SELECT id,project_id AS projectId,order_id AS orderId,transaction_no AS transactionNo,
                       plate_no AS plateNo,provider,provider AS paymentMethod,charge_type AS chargeType,amount_cents AS amountCents,
                       simulated,status,paid_at AS paidAt
                """ + source + " ORDER BY paid_at DESC,id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit",page.getPageSize())
                .param("offset",((long)page.getPageNo()-1)*page.getPageSize()).query().listOfRows();
        return new PageResult<>(rows,count);
    }

    public PageResult<Map<String, Object>> page(String kind, long projectId, PageParam page, String plate) {
        return page(kind,projectId,page,plate,MonthlyFilter.EMPTY);
    }

    public PageResult<Map<String,Object>> page(String kind,long projectId,PageParam page,String plate,MonthlyFilter filter) {
        if ("payment".equals(kind)) return payments(projectId,page,null,null,plate,null,null);
        ProjectAccess.Scope scope = access.current();
        scope.require(projectId);
        String source = switch (kind) {
            case "vehicle/monthly" -> "park_month_card";
            case "vehicle/free" -> "park_vehicle";
            case "vehicle/blacklist" -> "park_vehicle";
            case "session" -> "park_session";
            case "order" -> "park_order";
            case "exception" -> "park_exception";
            case "billing/rule" -> "park_fee_rule_version";
            default -> throw CatalogErrors.invalid("未知的查询类型");
        };
        String fields = switch (kind) {
            case "vehicle/free", "vehicle/blacklist" ->
                    "id,project_id AS projectId,plate_no AS plateNo,vehicle_type AS vehicleType,vehicle_type_id AS vehicleTypeId,enabled,remark," +
                    "(SELECT t.name FROM park_vehicle_type t WHERE t.id=park_vehicle.vehicle_type_id AND t.tenant_id=park_vehicle.tenant_id AND t.deleted=0) AS typeName";
            case "vehicle/monthly" -> """
                    id,project_id AS projectId,plate_no AS plateNo,starts_at AS startsAt,ends_at AS endsAt,enabled,
                    space_no AS spaceNo,space_name AS spaceName,space_count AS spaceCount,package_months AS packageMonths,revision,renewal_start AS renewalStart,
                    owner_no AS ownerNo,area_ids AS areaIds,plate_notes AS plateNotes,owner_name AS ownerName,mobile,address,due_cents AS dueCents,paid_cents AS paidCents,remark,
                    vehicle_type_id AS vehicleTypeId,
                    (SELECT t.name FROM park_vehicle_type t WHERE t.tenant_id=park_month_card.tenant_id
                      AND t.id=park_month_card.vehicle_type_id AND t.deleted=0) AS typeName
                    """;
            case "session" -> """
                    id,project_id AS projectId,plate_no AS plateNo,vehicle_type AS vehicleType,status,monthly_overflow AS monthlyOverflow,promoted_at AS promotedAt,
                    entry_lane_id AS entryLaneId, exit_lane_id AS exitLaneId,entry_at AS entryAt,exit_at AS exitAt
                    """;
            case "order" -> """
                    id,project_id AS projectId,session_id AS sessionId,plate_no AS plateNo,rule_version_id AS ruleVersion,
                    status,original_cents AS originalCents,discount_cents AS discountCents,due_cents AS dueCents,
                    paid_cents AS paidCents,created_at AS createdAt,paid_at AS paidAt
                    """;
            case "exception" -> "id,project_id AS projectId,plate_no AS plateNo,reason,status,occurred_at AS occurredAt";
            case "billing/rule" -> """
                    id,project_id AS projectId,rule_id AS ruleId,version_number AS versionNumber,effective_at AS effectiveAt,
                    free_seconds AS freeSeconds,deduct_free AS deductFree,first_hour_cents AS firstHourCents,
                    later_hour_cents AS laterHourCents,max_cents AS maxCents,grace_seconds AS graceSeconds, billing_mode AS billingMode, rate_json AS rateJson, billing_zone AS billingZone
                    """;
            default -> throw new IllegalArgumentException("Unknown parking read view");
        };
        String where = " FROM " + source + " WHERE tenant_id=:tenant AND project_id=:project";
        var parameters = new java.util.HashMap<String, Object>();
        parameters.put("tenant", scope.tenantId());
        parameters.put("project", projectId);
        if ("vehicle/monthly".equals(kind)) {
            ZoneId zone = filter.hasRange() ? ZoneId.of(jdbc.sql(
                    "SELECT timezone FROM park_project WHERE tenant_id=? AND id=? AND deleted=0")
                    .params(scope.tenantId(),projectId).query(String.class).optional()
                    .orElseThrow(CatalogErrors::notFound)) : ZoneOffset.UTC;
            where += filter.conditions(plate,zone,Instant.now(),parameters);
            fields += ", " + MonthlyFilter.STATUS;
        }
        if ("vehicle/free".equals(kind)) {
            where += " AND vehicle_type IN ('FREE','VIP')";
        }
        if ("vehicle/blacklist".equals(kind)) {
            where += " AND vehicle_type='BLACKLIST'";
        }
        if (!"vehicle/monthly".equals(kind) && plate != null && !plate.isBlank() && !"billing/rule".equals(kind)) {
            where += " AND plate_no LIKE CONCAT('%',:plate,'%')";
            parameters.put("plate", plate);
        }
        long count = jdbc.sql("SELECT COUNT(*)" + where).params(parameters).query(Long.class).single();
        var rows = jdbc.sql("SELECT " + fields + where + " ORDER BY id DESC LIMIT :limit OFFSET :offset")
                .params(parameters).param("limit", page.getPageSize())
                .param("offset", ((long) page.getPageNo() - 1) * page.getPageSize()).query().listOfRows();
        return new PageResult<>(rows, count);
    }

    public PageResult<Map<String,Object>> inPark(long project, PageParam page, InParkFilter filter, boolean showImages) {
        // Match the open visits shown in 进出记录 without exposing its device or billing fields.
        var visits = visits(project, page, filter.visits(), false, false);
        var rows = visits.getList().stream().map(visit -> {
            Map<String,Object> row = new java.util.LinkedHashMap<>();
            for (String key : java.util.List.of("id","projectId","plateNo","plateColor","vehicleType","monthlyOverflow","promotedAt",
                    "status","projectName","areaName","entryAt","entryLaneId")) {
                row.put(key,visit.get(key));
            }
            if (showImages) {
                row.put("imageId",visit.get("imageId"));
                row.put("plateImageId",visit.get("plateImageId"));
                row.put("ossFullId",visit.get("ossFullId"));
                row.put("ossPlateId",visit.get("ossPlateId"));
            }
            return row;
        }).toList();
        return new PageResult<>(rows,visits.getTotal());
    }

    public PageResult<Map<String, Object>> passages(long project, PageParam page, PassageFilter filter,
                                                    boolean realtimeOnly, boolean showOrders) {
        return passagePage(passageQuery(project,filter,realtimeOnly,false),page,showOrders);
    }

    public java.util.List<String> inParkPlates(long project, String keyword) {
        String plate = keyword.strip().toUpperCase(java.util.Locale.ROOT);
        if (plate.length() < 2 || plate.length() > 24) throw CatalogErrors.invalid("请输入至少两位车牌");
        var query = passageQuery(project, new InParkFilter(plate, null, null).visits(), false, true);
        return jdbc.sql("SELECT r.plate_no " + query.source() + " ORDER BY r.occurred_at DESC,r.id DESC LIMIT 10")
                .params(query.params()).query(String.class).list();
    }

    public PageResult<Map<String,Object>> visits(long project, PageParam page, PassageFilter filter,
                                                 boolean realtimeOnly, boolean showOrders) {
        return passagePage(passageQuery(project,filter,realtimeOnly,true),page,showOrders);
    }

    private PageResult<Map<String,Object>> passagePage(PassageQuery query, PageParam page, boolean showOrders) {
        long count = jdbc.sql("SELECT COUNT(*)" + query.source()).params(query.params()).query(Long.class).single();
        var rows = passageRows(query, showOrders, page.getPageSize(), (long)(page.getPageNo()-1)*page.getPageSize(), null);
        return new PageResult<>(rows, count);
    }

    // Ingestion order keeps backdated entries separate from earlier unmatched camera reads.
    public PageResult<Map<String,Object>> workbenchPassages(long project, PageParam page, boolean showOrders) {
        var scope = access.current();
        scope.require(project);
        String source = """
                FROM (
                    SELECT plate_no,visit_no,MAX(id) AS latest_id,
                           MAX(CASE WHEN direction='ENTRY' THEN id END) AS entry_id,
                           MAX(CASE WHEN direction='EXIT' THEN id END) AS exit_id
                    FROM (
                        SELECT changes.*,SUM(CASE WHEN direction='ENTRY' AND prior_dir='EXIT' THEN 1 ELSE 0 END)
                            OVER (PARTITION BY plate_no ORDER BY id ROWS UNBOUNDED PRECEDING) AS visit_no
                        FROM (
                            SELECT e.id,e.plate_no,e.direction,
                                   LAG(e.direction) OVER (PARTITION BY e.plate_no ORDER BY e.id) AS prior_dir
                            FROM park_pass_record e
                            WHERE e.tenant_id=:tenant AND e.project_id=:project
                              AND e.inner_area_id IS NULL AND e.direction IN ('ENTRY','EXIT') AND e.plate_no<>'' AND e.occurred_at IS NOT NULL
                              AND (e.event_type='MANUAL_ENTRY' OR (e.historical=FALSE AND e.event_type='PLATE_RECOGNITION'))
                              AND COALESCE(e.decision,'') NOT IN ('CHARGE_CANCELLED','INNER_ACTIVE','NO_PLATE','HISTORY_ONLY','LANE_DENIED','BLACKLIST',
                                  'PARK_FULL','NO_FEE_RULE','GATE_UNAVAILABLE','PROJECT_DISABLED','DUPLICATE_ENTRY')
                        ) changes
                    ) cycles
                    GROUP BY plate_no,visit_no
                ) feed
                JOIN park_pass_record r ON r.id=COALESCE(feed.entry_id,feed.exit_id)
                LEFT JOIN park_pass_record x ON x.id=feed.exit_id
                    AND x.tenant_id=r.tenant_id AND x.project_id=r.project_id
                WHERE r.tenant_id=:tenant AND r.project_id=:project
                """;
        return passagePage(new PassageQuery(source, Map.of("tenant",scope.tenantId(),"project",project),true,true),
                page,showOrders);
    }

    record PassageQuery(String source, Map<String,Object> params, boolean visits, boolean workbench) {}

    PassageQuery passageQuery(long project, PassageFilter filter, boolean realtimeOnly, boolean visits) {
        var scope = access.current();
        scope.require(project);
        var params = new java.util.HashMap<String, Object>();
        params.put("tenant", scope.tenantId());
        params.put("project", project);
        return new PassageQuery(visits ? filter.visitSource(realtimeOnly,params) : filter.source(realtimeOnly,params), params, visits, false);
    }

    java.util.List<Map<String,Object>> passageRows(PassageQuery query, boolean showOrders, int limit, long offset, Long before) {
        var params = new java.util.HashMap<>(query.params());
        String source = query.source();
        if (before != null) {
            source += " AND r.id<:before";
            params.put("before",before);
        }
        String pairFields = query.visits() ? """
                ,%s AS visit_exit_at,
                %s AS visit_exit_lane,
                x.session_id AS exit_session,x.device_id AS exit_device,x.event_id AS exit_event,
                x.image_id AS exit_image_id,x.plate_image_id AS exit_plate_image_id,
                CASE WHEN x.oss_full_path IS NOT NULL THEN x.id END AS exit_oss_full_id,
                CASE WHEN x.oss_plate_path IS NOT NULL THEN x.id END AS exit_oss_plate_id
                """.formatted(query.workbench() ? "x.occurred_at" : "COALESCE(v.exit_at,x.occurred_at)",
                        query.workbench() ? "x.lane_id" : "COALESCE(v.exit_lane_id,x.lane_id)") : "";
        if (query.workbench()) pairFields += ",feed.latest_id AS latest_id,feed.exit_id AS exit_passage_id,x.popup_timeout_at AS exit_timeout_at,x.decision AS exit_decision ";
        String manualJoins = query.visits() ? """
                LEFT JOIN park_desk_release dr ON dr.passage_id=(
                    SELECT MAX(dr2.passage_id) FROM park_desk_release dr2
                    JOIN park_pass_record dp ON dp.id=dr2.passage_id AND dp.tenant_id=dr2.tenant_id
                        AND dp.project_id=dr2.project_id AND dp.inner_area_id IS NULL WHERE dr2.tenant_id=p.tenant_id
                        AND dr2.project_id=p.project_id AND dr2.session_id=COALESCE(p.exit_session,p.session_id))
                LEFT JOIN system_users du ON du.tenant_id=p.tenant_id AND du.id=dr.operator_id
                LEFT JOIN park_device_message xm ON xm.device_id=p.exit_device AND xm.event_id=p.exit_event
                     AND xm.tenant_id=p.tenant_id AND xm.project_id=p.project_id AND xm.topic='workbench/manual-plate'
                LEFT JOIN system_users bu ON bu.tenant_id=p.tenant_id AND bu.id=p.manual_operator_id
                LEFT JOIN system_users eu ON eu.tenant_id=p.tenant_id AND m.topic='workbench/manual-plate'
                     AND eu.id=JSON_UNQUOTE(JSON_EXTRACT(m.normalized_payload,'$.data.operatorId'))
                LEFT JOIN system_users xu ON xu.tenant_id=p.tenant_id
                     AND xu.id=JSON_UNQUOTE(JSON_EXTRACT(xm.normalized_payload,'$.data.operatorId'))
                """ : "";
        String visitFields = query.visits() ? """
                CASE WHEN p.visit_exit_at IS NULL THEN 'IN_PARK' ELSE 'EXITED' END AS status,
                (SELECT lot.name FROM park_project lot WHERE lot.tenant_id=p.tenant_id AND lot.id=p.project_id AND lot.deleted=0) AS projectName,
                CASE WHEN p.direction='ENTRY' THEN CASE WHEN p.decision='VEHICLE_ENTERED' AND p.popup_timeout_at IS NOT NULL THEN p.popup_timeout_at ELSE p.occurred_at END END AS entryAt,
                CASE WHEN p.direction='ENTRY' THEN p.lane_id END AS entryLaneId,p.visit_exit_at AS exitAt,
                dr.method AS releaseMethod,COALESCE(NULLIF(du.nickname,''),du.username,CAST(dr.operator_id AS CHAR(20))) AS releaseOperator,
                dr.released_at AS releaseAt,
                CASE WHEN p.direction='EXIT' THEN NULL WHEN p.event_type='MANUAL_ENTRY' OR m.topic='workbench/manual-plate' THEN 'MANUAL' ELSE 'CAMERA' END AS entrySource,
                CASE WHEN p.visit_exit_at IS NULL THEN NULL WHEN xm.topic IS NOT NULL THEN 'MANUAL' ELSE 'CAMERA' END AS exitSource,
                CASE WHEN p.event_type='MANUAL_ENTRY' THEN COALESCE(NULLIF(bu.nickname,''),bu.username,CAST(p.manual_operator_id AS CHAR(20)))
                    WHEN p.direction='ENTRY' AND m.topic='workbench/manual-plate' THEN COALESCE(NULLIF(eu.nickname,''),eu.username,
                    JSON_UNQUOTE(JSON_EXTRACT(m.normalized_payload,'$.data.operatorId'))) END AS entryOperator,
                CASE WHEN p.event_type='MANUAL_ENTRY' THEN p.manual_remark
                    WHEN p.direction='ENTRY' AND m.topic='workbench/manual-plate' THEN JSON_UNQUOTE(JSON_EXTRACT(m.normalized_payload,'$.data.remark')) END AS entryRemark,
                COALESCE(NULLIF(xu.nickname,''),xu.username,JSON_UNQUOTE(JSON_EXTRACT(xm.normalized_payload,'$.data.operatorId'))) AS exitOperator,
                JSON_UNQUOTE(JSON_EXTRACT(xm.normalized_payload,'$.data.remark')) AS exitRemark,
                p.exit_image_id AS exitImageId,p.exit_plate_image_id AS exitPlateImageId,p.exit_oss_full_id AS exitOssFullId,p.exit_oss_plate_id AS exitOssPlateId
                """ : """
                s.status AS status,CASE WHEN s.status IN ('IN_PARK','PENDING_EXIT','EXITED') THEN s.entry_at END AS entryAt,
                s.exit_at AS exitAt
                """;
        if (query.workbench()) visitFields += ",p.exit_passage_id AS exitPassageId,p.popup_timeout_at AS popupTimeoutAt,p.exit_timeout_at AS exitTimeoutAt,p.exit_decision AS exitDecision ";
        // Payment resets due_cents to zero. Include payments in the total for this stay.
        String amounts = showOrders ? """
                ,o.status AS paymentStatus,o.paid_cents + o.due_cents AS payableCents,o.paid_cents AS paidCents
                """ : "";
        String orderJoin = showOrders ? """
                LEFT JOIN park_order o ON o.session_id=s.id AND o.tenant_id=p.tenant_id AND o.project_id=p.project_id AND o.status<>'CANCELLED'
                """ : "";
        return jdbc.sql("""
                SELECT p.id,p.project_id AS projectId,p.lane_id AS laneId,p.device_id AS deviceId,p.plate_no AS plateNo,
                       p.vehicle_type AS vehicleType,p.direction,p.decision,p.historical,p.occurred_at AS occurredAt,
                       CASE WHEN p.oss_full_path IS NOT NULL THEN p.id END AS ossFullId,
                       CASE WHEN p.oss_plate_path IS NOT NULL THEN p.id END AS ossPlateId,
                       p.image_id AS imageId,p.plate_image_id AS plateImageId,p.event_type AS eventType,
                       d.name AS deviceName,l.name AS laneName,a.name AS areaName,
                       JSON_UNQUOTE(JSON_EXTRACT(m.normalized_payload,'$.data.plateColor')) AS plateColor,
                       s.monthly_overflow AS monthlyOverflow,s.promoted_at AS promotedAt,s.vehicle_type AS sessionType,
                       en.name AS entryLaneName,ex.name AS exitLaneName,
                       %s %s
                FROM (SELECT r.* %s %s ORDER BY %s DESC LIMIT :limit OFFSET :offset) p
                LEFT JOIN park_session s ON s.id=%s AND s.tenant_id=p.tenant_id AND s.project_id=p.project_id
                LEFT JOIN park_device d ON d.id=p.device_id AND d.tenant_id=p.tenant_id AND d.project_id=p.project_id
                LEFT JOIN park_device_message m ON m.device_id=p.device_id AND m.event_id=p.event_id
                     AND m.tenant_id=p.tenant_id AND m.project_id=p.project_id
                LEFT JOIN park_lane l ON l.id=p.lane_id AND l.tenant_id=p.tenant_id AND l.project_id=p.project_id
                LEFT JOIN park_lane en ON en.id=%s AND en.tenant_id=p.tenant_id AND en.project_id=p.project_id
                LEFT JOIN park_lane ex ON ex.id=%s AND ex.tenant_id=p.tenant_id AND ex.project_id=p.project_id
                LEFT JOIN park_area a ON a.id=COALESCE(p.manual_area_id,en.area_id,l.area_id) AND a.tenant_id=p.tenant_id AND a.project_id=p.project_id
                %s
                ORDER BY %s DESC
                """.formatted(visitFields, amounts, pairFields, source, query.workbench() ? "feed.latest_id" : "r.id", query.visits() ? "COALESCE(p.exit_session,p.session_id)" : "p.session_id", query.visits() ? "CASE WHEN p.direction='ENTRY' THEN p.lane_id END" : "s.entry_lane_id",
                        query.visits() ? "p.visit_exit_lane" : "s.exit_lane_id",orderJoin + manualJoins, query.workbench() ? "p.latest_id" : "p.id")).params(params).param("limit",limit).param("offset",offset).query().listOfRows();
    }

    public PageResult<Map<String,Object>> manualGates(long project, PageParam page, String camera,
            String direction, Long fromMs, Long toMs, boolean successfulOnly) {
        var scope = access.current();
        scope.require(project);
        if (fromMs!=null && toMs!=null && fromMs>toMs) throw CatalogErrors.invalid("操作时间范围不正确");
        var params = new java.util.HashMap<String,Object>();
        params.put("tenant",scope.tenantId());
        params.put("project",project);
        String source = """
                FROM park_device_command c
                LEFT JOIN park_lane l ON l.id=c.lane_id AND l.tenant_id=c.tenant_id AND l.project_id=c.project_id
                LEFT JOIN park_device d ON d.id=c.device_id AND d.tenant_id=c.tenant_id AND d.project_id=c.project_id
                LEFT JOIN system_users u ON u.id=c.operator_id AND u.tenant_id=c.tenant_id
                WHERE c.tenant_id=:tenant AND c.project_id=:project AND c.simulated=0
                  AND c.operator_id IS NOT NULL AND c.event_id IS NULL
                  AND c.command_type IN ('HX_OPEN','VZ_OPEN','QY_OPEN')
                """;
        if (successfulOnly) source+=" AND c.status='EXECUTED'";
        if (camera!=null && !camera.isBlank()) {
            source+=" AND (LOCATE(:term,l.name)>0 OR LOCATE(:term,d.name)>0 OR LOCATE(:term,u.nickname)>0 OR LOCATE(:term,u.username)>0)";
            params.put("term",camera.strip());
        }
        if (direction!=null && !direction.isBlank()) {
            source+=" AND c.gate_direction=:direction";
            params.put("direction",direction);
        }
        if (fromMs!=null) {
            source+=" AND c.created_at>=:start";
            params.put("start",Instant.ofEpochMilli(fromMs).atOffset(ZoneOffset.UTC).toLocalDateTime());
        }
        if (toMs!=null) {
            source+=" AND c.created_at<:end";
            params.put("end",Instant.ofEpochMilli(toMs).atOffset(ZoneOffset.UTC).withNano(0).plusSeconds(1).toLocalDateTime());
        }
        long total=jdbc.sql("SELECT COUNT(*) "+source).params(params).query(Long.class).single();
        var rows=jdbc.sql("""
                SELECT c.id,c.project_id AS projectId,c.lane_id AS laneId,c.device_id AS deviceId,
                       'MANUAL_OPEN' AS decision,c.gate_direction AS direction,l.name AS laneName,d.name AS deviceName,
                       COALESCE(NULLIF(u.nickname,''),u.username,CAST(c.operator_id AS CHAR(20))) AS operatorName,
                       c.created_at AS occurredAt,c.replied_at AS repliedAt,c.status AS gateStatus,c.reason,
                       c.capture_image_id AS imageId,CASE WHEN c.capture_path IS NOT NULL THEN c.command_id END AS gatePicture
                """+source+" ORDER BY c.created_at DESC,c.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit",page.getPageSize()).param("offset",(long)(page.getPageNo()-1)*page.getPageSize())
                .query().listOfRows();
        return new PageResult<>(rows,total);
    }

    public PageResult<Map<String, Object>> recognition(long project, PageParam page, String plate, String camera,
                                                        String direction, Long fromMs, Long toMs) {
        var scope = access.current();
        scope.require(project);
        if (fromMs != null && toMs != null && fromMs > toMs) throw CatalogErrors.invalid("识别时间范围不正确");
        var params = new java.util.HashMap<String, Object>();
        params.put("tenant", scope.tenantId());
        params.put("project", project);
        String source = """
                FROM park_recognition r
                LEFT JOIN park_device d ON d.id=r.device_id AND d.tenant_id=r.tenant_id AND d.project_id=r.project_id
                LEFT JOIN park_lane l ON l.id=r.lane_id AND l.tenant_id=r.tenant_id AND l.project_id=r.project_id
                LEFT JOIN park_pass_record p ON p.device_id=r.device_id AND p.event_id=r.event_id
                     AND p.tenant_id=r.tenant_id AND p.project_id=r.project_id
                WHERE r.tenant_id=:tenant AND r.project_id=:project
                """;
        if (plate != null && !plate.isBlank()) {
            source += " AND LOCATE(:plate,r.plate_no)>0";
            params.put("plate", plate.strip());
        }
        if (camera != null && !camera.isBlank()) {
            source += " AND (LOCATE(:camera,d.name)>0 OR LOCATE(:camera,d.code)>0)";
            params.put("camera", camera.strip());
        }
        if (direction != null && !direction.isBlank()) {
            source += " AND r.direction=:direction";
            params.put("direction", direction);
        }
        if (fromMs != null) {
            source += " AND r.occurred_at>=:start";
            params.put("start", Instant.ofEpochMilli(fromMs).atOffset(ZoneOffset.UTC).toLocalDateTime());
        }
        if (toMs != null) {
            source += " AND r.occurred_at<:end";
            params.put("end", Instant.ofEpochMilli(toMs).atOffset(ZoneOffset.UTC).withNano(0).plusSeconds(1).toLocalDateTime());
        }
        long total = jdbc.sql("SELECT COUNT(*) " + source).params(params).query(Long.class).single();
        var rows = jdbc.sql("""
                SELECT r.id,r.project_id AS projectId,r.plate_no AS plateNo,r.recognition_status AS recognitionStatus,
                       r.direction,r.brand,r.historical,r.occurred_at AS occurredAt,r.received_at AS receivedAt,
                       p.vehicle_type AS vehicleType,p.decision,
                       (SELECT c.status FROM park_device_command c
                        WHERE c.tenant_id=r.tenant_id AND c.project_id=r.project_id AND c.device_id=r.device_id
                          AND c.event_id=r.event_id AND c.command_type IN ('HX_OPEN','VZ_OPEN','QY_OPEN') AND c.simulated=0
                        ORDER BY c.id DESC LIMIT 1) AS gateStatus,
                       d.name AS deviceName,d.code AS deviceSn,l.name AS laneName,
                       CASE WHEN p.oss_full_path IS NOT NULL THEN p.id END AS ossFullId,
                       CASE WHEN p.oss_plate_path IS NOT NULL THEN p.id END AS ossPlateId,
                       p.image_id AS imageId,p.plate_image_id AS plateImageId
                """ + source + " ORDER BY r.occurred_at DESC,r.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit",page.getPageSize()).param("offset",((long)page.getPageNo()-1)*page.getPageSize())
                .query().listOfRows();
        return new PageResult<>(rows, total);
    }

    public Map<String, Object> detailOrder(long projectId, long id) {
        ProjectAccess.Scope scope = access.current();
        scope.require(projectId);
        return jdbc.sql("""
                SELECT id,project_id AS projectId,session_id AS sessionId,plate_no AS plateNo,rule_version_id AS ruleVersion,
                       status,original_cents AS originalCents,discount_cents AS discountCents,due_cents AS dueCents,
                       paid_cents AS paidCents,created_at AS createdAt,paid_at AS paidAt
                  FROM park_order WHERE tenant_id=:tenant AND project_id=:project AND id=:id
                """).param("tenant", scope.tenantId()).param("project", projectId).param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(CatalogErrors::notFound);
    }
}
