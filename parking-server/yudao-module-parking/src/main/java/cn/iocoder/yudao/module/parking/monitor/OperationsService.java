package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogRespVO;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.monitor.dal.OperationsRepository;
import cn.iocoder.yudao.module.parking.monitor.dal.OperationsRepository.DailyMetric;
import cn.iocoder.yudao.module.parking.monitor.dal.OperationsRepository.LiveMetric;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.utc;

@Service
@RequiredArgsConstructor
public class OperationsService {
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final OperationsRepository repository;
    private final ParkingLedger ledger;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    public Overview overview(Long projectId) {
        ProjectAccess.Scope scope = access.current();
        if (projectId != null) {
            catalog.scopedProject(projectId, scope);
        }
        List<CatalogRespVO> projects = catalog.projectOptions().stream()
                .filter(project -> projectId == null || project.id().equals(projectId)).toList();
        if (projects.isEmpty()) {
            return new Overview(Totals.ZERO, List.of(), List.of(), List.of(), List.of());
        }
        List<Long> ids = projects.stream().map(CatalogRespVO::id).toList();
        var ranges = json.createArrayNode();
        var todayByProject = new java.util.HashMap<Long, String>();
        for (CatalogRespVO project : projects) {
            ZoneId zone = ZoneId.of(project.timezone());
            LocalDate current = LocalDate.now(zone);
            todayByProject.put(project.id(), current.toString());
            for (int days = 6; days >= 0; days--) {
                LocalDate date = current.minusDays(days);
                ranges.addObject().put("projectId", project.id()).put("date", date.toString())
                        .put("from", utc(date.atStartOfDay(zone).toInstant()).toString().replace('T', ' '))
                        .put("to", utc(date.plusDays(1).atStartOfDay(zone).toInstant()).toString().replace('T', ' '));
            }
        }
        List<DailyMetric> daily = repository.daily(scope.tenantId(), ranges.toString());
        List<LiveMetric> live = repository.live(scope.tenantId(), ids);
        List<ProjectMetric> details = new ArrayList<>();
        Totals total = Totals.ZERO;
        for (CatalogRespVO project : projects) {
            DailyMetric today = daily.stream().filter(metric -> metric.projectId() == project.id()
                    && metric.businessDate().equals(todayByProject.get(project.id()))).findFirst().orElseThrow();
            LiveMetric current = live.stream().filter(metric -> metric.projectId() == project.id()).findFirst().orElseThrow();
            Totals item = Totals.from(today, current);
            details.add(new ProjectMetric(project.id(), project.name(), item));
            total = total.plus(item);
        }
        details.sort(Comparator.comparingLong((ProjectMetric project) -> project.values().realCents()).reversed());
        Map<String, Totals> trend = new TreeMap<>();
        for (DailyMetric day : daily) {
            trend.merge(day.businessDate(), Totals.from(day, new LiveMetric(day.projectId(),0,0,0,0,0,0)), Totals::plus);
        }
        return new Overview(total, trend.entrySet().stream().map(entry -> new Trend(entry.getKey(), entry.getValue())).toList(),
                details, repository.passage(scope.tenantId(), ids), repository.alarms(scope.tenantId(), ids));
    }

    public void popupTimeout(long projectId, long passageId) {
        var scope = access.current();
        catalog.scopedProject(projectId, scope);
        repository.popupTimeout(scope.tenantId(), projectId, passageId);
    }

    public record WorkbenchSnapshot(long capacity, int remainingSpaces, cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings settings, List<Map<String,Object>> lanes) {}

    public WorkbenchSnapshot snapshot(long projectId, boolean showVideo) {
        var scope = access.current();
        var project = catalog.scopedProject(projectId, scope);
        long capacity = project.getCapacity();
        return new WorkbenchSnapshot(capacity, ledger.remainingSpaces(scope.tenantId(), projectId, capacity),
                ledger.settings(scope.tenantId(),projectId), repository.workbench(scope.tenantId(), projectId, showVideo));
    }

    public List<Map<String, Object>> workbench(long projectId, boolean showVideo) {
        var scope = access.current();
        catalog.scopedProject(projectId, scope);
        return repository.workbench(scope.tenantId(), projectId, showVideo);
    }

    public record Totals(long realCents, long mockCents, long receivableCents, long entries, long exits, long present,
                         long monthly, long online, long offline, long exceptions, long unpaid) {
        static final Totals ZERO = new Totals(0,0,0,0,0,0,0,0,0,0,0);

        static Totals from(DailyMetric day, LiveMetric live) {
            return new Totals(day.realCents(), day.mockCents(), day.receivableCents(), day.entries(), day.exits(),
                    live.present(), live.monthly(), live.online(), live.offline(), live.exceptions(), live.unpaid());
        }

        Totals plus(Totals other) {
            return new Totals(realCents+other.realCents,mockCents+other.mockCents,receivableCents+other.receivableCents,
                    entries+other.entries,exits+other.exits,present+other.present,monthly+other.monthly,
                    online+other.online,offline+other.offline,exceptions+other.exceptions,unpaid+other.unpaid);
        }
    }

    public record Trend(String date, Totals values) {}
    public record ProjectMetric(long id, String name, Totals values) {}
    public record Overview(Totals totals, List<Trend> trend, List<ProjectMetric> projects,
                           List<Map<String, Object>> latestPassage, List<Map<String, Object>> alarms) {}
}
