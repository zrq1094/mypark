package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

public record PassageFilter(@Size(max=24) String plate, String orderStatus, Long entryFromMs, Long entryToMs,
                            Long exitFromMs, Long exitToMs) {
    private static final Set<String> STATES = Set.of("PENDING_ENTRY","IN_PARK","PENDING_EXIT","EXITED","CANCELLED","NONE");

    String source(boolean realtimeOnly, Map<String,Object> params) {
        boolean entry = entryFromMs != null || entryToMs != null;
        boolean exit = exitFromMs != null || exitToMs != null;
        boolean status = orderStatus != null && !orderStatus.isBlank();
        String sql = " FROM park_pass_record r";
        if (entry || exit || status) {
            sql += " LEFT JOIN park_session v ON v.tenant_id=r.tenant_id AND v.project_id=r.project_id AND v.id=r.session_id";
        }
        sql += " WHERE r.tenant_id=:tenant AND r.project_id=:project";
        if (realtimeOnly) sql += " AND r.historical=FALSE";
        if (plate != null && !plate.isBlank()) {
            sql += " AND LOCATE(:plate,r.plate_no)>0";
            params.put("plate",plate.strip());
        }
        if (status) {
            if (!STATES.contains(orderStatus)) throw CatalogErrors.invalid("订单状态不正确");
            if ("NONE".equals(orderStatus)) sql += " AND v.id IS NULL";
            else {
                sql += " AND v.status=:orderStatus";
                params.put("orderStatus",orderStatus);
            }
        }
        // Match the entry time actually displayed, excluding unconfirmed or cancelled attempts.
        if (entry) {
            sql += " AND v.status IN ('IN_PARK','PENDING_EXIT','EXITED')";
            sql += range("entry",entryFromMs,entryToMs,params);
        }
        if (exit) sql += range("exit",exitFromMs,exitToMs,params);
        return sql;
    }

    // Group repeated camera reads into one visit. Only the first entry after an exit starts a row.
    // Resolve the pair before applying date filters so the filter cannot change the visit's status.
    String visitSource(boolean realtimeOnly, Map<String,Object> params) {
        String scope = "e.tenant_id=:tenant AND e.project_id=:project AND e.inner_area_id IS NULL AND e.plate_no IS NOT NULL"
                + " AND e.plate_no<>'' AND e.direction IN ('ENTRY','EXIT') AND e.occurred_at IS NOT NULL"
                + " AND (e.event_type<>'PASSAGE_CONFIRMED' OR e.decision IN ('VEHICLE_ENTERED','VEHICLE_EXITED'))";
        scope += " AND COALESCE(e.decision,'') NOT IN ('CHARGE_CANCELLED','INNER_ACTIVE')";
        scope += """
                 AND NOT (e.direction='ENTRY' AND (
                     e.event_type='PASSAGE_CONFIRMED' OR COALESCE(e.decision,'') IN
                     ('MANUAL_REQUIRED','DUPLICATE_ENTRY','LANE_DENIED','BLACKLIST','PARK_FULL','NO_FEE_RULE','GATE_UNAVAILABLE','PROJECT_DISABLED')))
                """;
        if (realtimeOnly) scope += " AND e.historical=FALSE";
        // A previously unmatched camera read must not close a subsequently backdated manual entry.
        else scope += """
                 AND NOT ((e.direction='ENTRY' OR (e.direction='EXIT' AND e.session_id IS NULL
                     AND e.decision IN ('RECOGNIZED_ONLY','NO_CHARGE'))) AND EXISTS (
                         SELECT 1 FROM park_pass_record m WHERE m.tenant_id=e.tenant_id
                         AND m.project_id=e.project_id AND m.plate_no=e.plate_no
                         AND m.event_type='MANUAL_ENTRY' AND m.id>e.id AND m.occurred_at<=e.occurred_at))
                """;
        if (plate != null && !plate.isBlank()) {
            scope += " AND LOCATE(:plate,e.plate_no)>0";
            params.put("plate",plate.strip());
        }
        String sql = """
                FROM (
                    SELECT changes.id,changes.direction,
                           LEAD(changes.id) OVER (PARTITION BY changes.plate_no ORDER BY changes.occurred_at,changes.id) AS next_id
                    FROM (
                        SELECT e.id,e.direction,e.plate_no,e.occurred_at,
                               LEAD(e.direction) OVER (PARTITION BY e.plate_no ORDER BY e.occurred_at,e.id) AS next_dir,
                               LAG(e.direction) OVER (PARTITION BY e.plate_no ORDER BY e.occurred_at,e.id) AS prev_dir
                        FROM park_pass_record e WHERE %s
                    ) changes
                    WHERE (changes.direction='ENTRY' AND (changes.next_dir IS NULL OR changes.next_dir='EXIT'))
                       OR (changes.direction='EXIT' AND (changes.prev_dir IS NULL OR changes.prev_dir='ENTRY'))
                    UNION ALL
                    SELECT e.id,'SETTLED',NULL
                    FROM park_desk_release dr
                    JOIN park_pass_record e ON e.id=dr.passage_id AND e.tenant_id=dr.tenant_id AND e.project_id=dr.project_id
                    JOIN park_session os ON os.id=dr.session_id AND os.tenant_id=e.tenant_id AND os.project_id=e.project_id
                    WHERE %s AND os.entry_at IS NULL AND e.direction='EXIT'
                      AND COALESCE((SELECT prior_read.direction FROM park_pass_record prior_read
                          WHERE prior_read.tenant_id=e.tenant_id AND prior_read.project_id=e.project_id
                            AND prior_read.inner_area_id IS NULL AND prior_read.plate_no=e.plate_no AND prior_read.direction IN ('ENTRY','EXIT') AND COALESCE(prior_read.decision,'')<>'CHARGE_CANCELLED'
                            AND (prior_read.occurred_at<e.occurred_at OR (prior_read.occurred_at=e.occurred_at AND prior_read.id<e.id))
                            AND (prior_read.event_type<>'PASSAGE_CONFIRMED' OR prior_read.decision IN ('VEHICLE_ENTERED','VEHICLE_EXITED'))
                            %s ORDER BY prior_read.occurred_at DESC,prior_read.id DESC LIMIT 1),'EXIT')='EXIT'
                ) paired
                JOIN park_pass_record r ON r.id=paired.id AND r.tenant_id=:tenant AND r.project_id=:project
                LEFT JOIN park_pass_record x ON x.id=CASE WHEN paired.direction='SETTLED' THEN paired.id ELSE paired.next_id END AND x.tenant_id=r.tenant_id AND x.project_id=r.project_id
                    AND x.plate_no=r.plate_no AND x.direction='EXIT'
                LEFT JOIN park_session v ON v.id=r.session_id AND v.tenant_id=r.tenant_id AND v.project_id=r.project_id
                    AND v.plate_no=r.plate_no AND v.exit_at>=r.occurred_at
                WHERE paired.direction IN ('ENTRY','SETTLED')
                """.formatted(scope,scope,realtimeOnly ? "AND prior_read.historical=FALSE" : "");
        if (orderStatus != null && !orderStatus.isBlank()) {
            sql += switch (orderStatus) {
                case "IN_PARK" -> " AND COALESCE(v.exit_at,x.occurred_at) IS NULL";
                case "EXITED" -> " AND COALESCE(v.exit_at,x.occurred_at) IS NOT NULL";
                default -> throw CatalogErrors.invalid("订单状态不正确");
            };
        }
        return sql + range("entry","CASE WHEN r.direction='ENTRY' THEN r.occurred_at END",entryFromMs,entryToMs,params)
                + range("exit","COALESCE(v.exit_at,x.occurred_at)",exitFromMs,exitToMs,params);
    }

    private static String range(String field, Long from, Long to, Map<String,Object> params) {
        return range(field,"v."+field+"_at",from,to,params);
    }

    private static String range(String field, String column, Long from, Long to, Map<String,Object> params) {
        if (from != null && to != null && from > to) throw CatalogErrors.invalid("开始时间不能晚于结束时间");
        String sql = "";
        if (from != null) {
            params.put(field+"From",Instant.ofEpochMilli(from).atOffset(ZoneOffset.UTC).withNano(0).toLocalDateTime());
            sql += " AND "+column+">=:"+field+"From";
        }
        if (to != null) {
            params.put(field+"Until",Instant.ofEpochMilli(to).atOffset(ZoneOffset.UTC).withNano(0).plusSeconds(1).toLocalDateTime());
            sql += " AND "+column+"<:"+field+"Until";
        }
        return sql;
    }
}
