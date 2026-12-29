package cn.iocoder.yudao.module.parking.catalog.service;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogPageReqVO;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogRespVO;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogSaveReqVO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.AreaDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.CatalogDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.DeviceDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.LaneDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.ProjectDO;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.AreaMapper;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.DeviceMapper;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.LaneMapper;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.ProjectMapper;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CatalogService {
    private final ProjectAccess access;
    private final cn.iocoder.yudao.module.system.service.tenant.TenantService directory;
    private final ProjectMapper projects;
    private final AreaMapper areas;
    private final LaneMapper lanes;
    private final DeviceMapper devices;
    private final cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets cameraSecrets;

    public PageResult<CatalogRespVO> page(CatalogType type, CatalogPageReqVO request) {
        ProjectAccess.Scope scope = access.current();
        if (request.getProjectId() != null) {
            scope.require(request.getProjectId());
        }
        if (!scope.unrestricted() && scope.projectIds().isEmpty()) {
            return new PageResult<>(List.of(), 0L);
        }
        return switch (type) {
            case PROJECT -> page(projects, request, scope, "id", null);
            case AREA -> page(areas, request, scope, "project_id", null);
            case LANE -> page(lanes, request, scope, "project_id", "area_id");
            case DEVICE -> devicePage(request, scope);
        };
    }

    public record Owner(Long id, String name) {}

    public List<Owner> ownerOptions() {
        ProjectAccess.Scope scope = access.current();
        boolean all = access.canChooseProject();
        return directory.getTenantListByStatus(0).stream()
                .filter(item -> all || item.getId() == scope.tenantId())
                .map(item -> new Owner(item.getId(), item.getName())).toList();
    }

    public List<CatalogRespVO> projectOptions() {
        ProjectAccess.Scope scope = access.current();
        if (!scope.unrestricted() && scope.projectIds().isEmpty()) {
            return List.of();
        }
        return projects.selectList(new QueryWrapper<ProjectDO>()
                .eq("tenant_id", scope.tenantId())
                .in(!scope.unrestricted(), "id", scope.projectIds())
                .orderByAsc("name", "id")).stream().map(this::response).toList();
    }

    public CatalogRespVO get(CatalogType type, long id) {
        ProjectAccess.Scope scope = access.current();
        CatalogDO item = switch (type) {
            case PROJECT -> scopedProject(id, scope);
            case AREA -> {
                AreaDO area = lookup(areas, id, scope);
                scope.require(area.getProjectId());
                yield area;
            }
            case LANE -> {
                LaneDO lane = lookup(lanes, id, scope);
                scope.require(lane.getProjectId());
                yield lane;
            }
            case DEVICE -> {
                DeviceDO device = lookup(devices, id, scope);
                scope.require(device.getProjectId());
                yield device;
            }
        };
        return response(item, true);
    }

    @Transactional
    public Long save(CatalogType type, CatalogSaveReqVO request, boolean updating) {
        ProjectAccess.Scope scope = access.current();
        if (updating && request.id() == null) {
            throw CatalogErrors.invalid("缺少资料编号");
        }
        if (type != CatalogType.PROJECT && (request.code() == null || request.code().isBlank()))
            throw CatalogErrors.invalid("请输入编号");
        if (type == CatalogType.LANE && !request.code().matches("[0-9]{1,64}"))
            throw CatalogErrors.invalid("车道编号只能填写数字");
        try {
            return switch (type) {
                case PROJECT -> saveProject(request, updating, scope);
                case AREA -> saveArea(request, updating, scope);
                case LANE -> saveLane(request, updating, scope);
                case DEVICE -> saveDevice(request, updating, scope);
            };
        } catch (DuplicateKeyException exception) {
            throw CatalogErrors.duplicate();
        }
    }

    @Transactional
    public void delete(CatalogType type, long id) {
        ProjectAccess.Scope scope = access.current();
        switch (type) {
            case PROJECT -> {
                scope.requireTenantAdministrator();
                lock(projects, id, scope);
                checkEmpty(areas, "project_id", id, scope, "停车场下还有停车区域，请先删除区域");
                remove(projects, id, scope);
            }
            case AREA -> {
                scope.require(lock(areas, id, scope).getProjectId());
                checkEmpty(lanes, "area_id", id, scope, "停车区域下还有车道，请先删除车道");
                remove(areas, id, scope);
            }
            case LANE -> {
                scope.require(lock(lanes, id, scope).getProjectId());
                checkEmpty(devices, "lane_id", id, scope, "车道下还有设备，请先删除设备");
                remove(lanes, id, scope);
            }
            case DEVICE -> {
                scope.require(lock(devices, id, scope).getProjectId());
                remove(devices, id, scope);
            }
        }
    }

    private <T extends CatalogDO> void remove(BaseMapperX<T> mapper, long id, ProjectAccess.Scope scope) {
        if (mapper.delete(new QueryWrapper<T>().eq("tenant_id", scope.tenantId()).eq("id", id)) != 1) {
            throw CatalogErrors.notFound();
        }
    }

    private <T extends CatalogDO> void checkEmpty(BaseMapperX<T> mapper, String column, long id,
            ProjectAccess.Scope scope, String message) {
        if (mapper.selectOne(new QueryWrapper<T>().eq("tenant_id", scope.tenantId())
                .eq(column, id).last("LIMIT 1 FOR UPDATE")) != null) {
            throw CatalogErrors.invalid(message);
        }
    }

    public ProjectDO scopedProject(long id, ProjectAccess.Scope scope) {
        scope.require(id);
        return lookup(projects, id, scope);
    }

    private <T extends CatalogDO> PageResult<CatalogRespVO> page(BaseMapperX<T> mapper, CatalogPageReqVO request,
            ProjectAccess.Scope scope, String projectColumn, String filterColumn) {
        QueryWrapper<T> query = new QueryWrapper<T>()
                .eq("tenant_id", scope.tenantId())
                .in(!scope.unrestricted(), projectColumn, scope.projectIds())
                .eq(request.getProjectId() != null, projectColumn, request.getProjectId())
                .eq(request.getEnabled() != null, "enabled", request.getEnabled())
                .like(request.getName() != null && !request.getName().isBlank(), "name", request.getName())
                .orderByDesc("id");
        if ("area_id".equals(filterColumn) && request.getAreaId() != null) {
            query.eq(filterColumn, request.getAreaId());
        }
        if ("lane_id".equals(filterColumn) && request.getLaneId() != null) {
            query.eq(filterColumn, request.getLaneId());
        }
        PageResult<T> page = mapper.selectPage(request, query);
        return new PageResult<>(page.getList().stream().map(this::response).toList(), page.getTotal());
    }

    private PageResult<CatalogRespVO> devicePage(CatalogPageReqVO request, ProjectAccess.Scope scope) {
        var result = page(devices, request, scope, "project_id", "lane_id");
        var rows = result.getList();
        var ids = rows.stream().map(CatalogRespVO::laneId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return result;
        var byId = lanes.selectList(new QueryWrapper<LaneDO>()
                .select("id", "project_id", "name")
                .eq("tenant_id", scope.tenantId())
                .in("project_id", rows.stream().map(CatalogRespVO::projectId).distinct().toList())
                .in("id", ids)).stream().collect(java.util.stream.Collectors.toMap(LaneDO::getId, lane -> lane));
        return new PageResult<>(rows.stream().map(row -> {
            var lane = byId.get(row.laneId());
            if (lane == null || !Objects.equals(row.projectId(), lane.getProjectId())) return row;
            return row.toBuilder().laneName(lane.getName()).build();
        }).toList(), result.getTotal());
    }

    private Long saveProject(CatalogSaveReqVO request, boolean updating, ProjectAccess.Scope scope) {
        if (!updating) {
            scope.requireTenantAdministrator();
        }
        if (request.capacity() == null) {
            throw CatalogErrors.invalid("请输入车位容量");
        }
        ProjectDO project = updating ? scopedProject(request.id(), scope) : new ProjectDO();
        String timezone = Objects.requireNonNullElse(request.timezone(), updating ? project.getTimezone() : "Asia/Shanghai");
        try {
            project.setTimezone(ZoneId.of(timezone).getId());
        } catch (DateTimeException exception) {
            throw CatalogErrors.invalid("请输入有效项目时区，例如 Asia/Shanghai");
        }
        Long owner = request.ownerProjectId();
        if (owner == null) {
            owner = updating && project.getOwnerProjectId() != null ? project.getOwnerProjectId() : scope.tenantId();
        }
        if (!Objects.equals(owner, project.getOwnerProjectId())) {
            if (owner != scope.tenantId() && !access.canChooseProject()) throw CatalogErrors.scope();
            directory.validTenant(owner);
            project.setOwnerProjectId(owner);
        }
        project.setCapacity(request.capacity());
        if (request.address() != null) {
            project.setAddress(request.address().trim());
        }
        if (request.latitude() != null || request.longitude() != null) {
            ProjectGeocoder.validate(request.latitude(), request.longitude());
            project.setLatitude(request.latitude());
            project.setLongitude(request.longitude());
        } else if (Boolean.TRUE.equals(request.clearCoordinates())) {
            project.setLatitude(null);
            project.setLongitude(null);
        }
        if (updating) return persist(projects, project, request, scope);
        var pool = new java.util.ArrayList<Integer>(9000);
        for (int i = 1000; i <= 9999; i++) pool.add(i);
        java.util.Collections.shuffle(pool);
        for (int code : pool) {
            project.setCode(Integer.toString(code));
            try {
                return persist(projects, project, request, scope);
            } catch (DuplicateKeyException collision) {
                project.setId(null);
            }
        }
        throw CatalogErrors.invalid("四位车场编号已用完");
    }

    private Long saveArea(CatalogSaveReqVO request, boolean updating, ProjectAccess.Scope scope) {
        long projectId = requireProject(request.projectId(), scope);
        AreaDO area = updating ? lookup(areas, request.id(), scope) : new AreaDO();
        if (updating) {
            scope.require(area.getProjectId());
            requireSameParent(area.getProjectId(), projectId);
        }
        area.setProjectId(projectId);
        if (request.capacity() == null) throw CatalogErrors.invalid("请输入区域车位数");
        area.setCapacity(request.capacity());
        area.setAreaKind(option(request.areaKind(), Set.of("INNER", "OUTER"), "区域类型"));
        return persist(areas, area, request, scope);
    }

    private Long saveLane(CatalogSaveReqVO request, boolean updating, ProjectAccess.Scope scope) {
        long projectId = requireProject(request.projectId(), scope);
        AreaDO area = lock(areas, request.areaId(), scope);
        requireSameParent(area.getProjectId(), projectId);
        LaneDO lane = updating ? lock(lanes, request.id(), scope) : new LaneDO();
        if (updating) {
            scope.require(lane.getProjectId());
            if (lane.getProjectId() != projectId) {
                moveLaneBindings(scope.tenantId(), lane.getId(), lane.getProjectId(), projectId);
            }
        }
        lane.setProjectId(projectId);
        lane.setAreaId(area.getId());
        Long oss = request.ossServiceId();
        // Omission preserves bindings for older clients. Zero explicitly unbinds.
        if (oss != null && !oss.equals(lane.getOssServiceId())) {
            if (oss > 0 && !oss.equals(lanes.enabledOss(scope.tenantId(), oss))) {
                throw CatalogErrors.invalid("请选择当前租户已启用的 OSS 服务");
            }
            lane.setOssServiceId(oss == 0 ? null : oss);
        }
        lane.setDirection(option(request.direction(), Set.of("ENTRY", "EXIT"), "通道方向"));
        return persist(lanes, lane, request, scope);
    }

    // V029 cascades project_id to devices when the lane is saved in this transaction.
    private void moveLaneBindings(long tenant, long lane, long source, long target) {
        var bound = devices.selectList(new QueryWrapper<DeviceDO>()
                .eq("tenant_id", tenant).eq("project_id", source).eq("lane_id", lane).last("FOR UPDATE"));
        for (DeviceDO device : bound) {
            if (device.getCameraSecret() == null || device.getCameraSecret().length == 0) continue;
            var secret = cameraSecrets.move(device.getCameraSecret(), tenant, source, target, device.getCode());
            int updated = devices.update(null, new UpdateWrapper<DeviceDO>()
                    .eq("tenant_id", tenant).eq("project_id", source).eq("lane_id", lane)
                    .eq("id", device.getId()).set("camera_secret", secret));
            if (updated != 1) throw CatalogErrors.invalid("设备绑定已变化，请刷新后重试");
        }
        lanes.moveRules(tenant, lane, source, target);
    }

    private Long saveDevice(CatalogSaveReqVO request, boolean updating, ProjectAccess.Scope scope) {
        long projectId = requireProject(request.projectId(), scope);
        LaneDO lane = lock(lanes, request.laneId(), scope);
        requireSameParent(lane.getProjectId(), projectId);
        String brand = option(request.brand(), Set.of("VZ", "HX", "QY", "SFM", "GENERIC", "SIMULATOR"), "设备品牌");
        if (Set.of("HX","VZ","QY").contains(brand) && (request.code().length() > 60 || Set.of("platform", "health").contains(request.code()))) {
            throw CatalogErrors.invalid("相机设备编号最长 60 位，不能使用 platform 或 health");
        }
        DeviceDO device = updating ? lock(devices, request.id(), scope) : new DeviceDO();
        Long sourceProject = device.getProjectId();
        if (updating) scope.require(sourceProject);
        boolean brandChanged = updating && !brand.equals(device.getBrand());
        boolean identityChanged = updating && (!Objects.equals(sourceProject, projectId)
                || !Objects.equals(device.getCode(), request.code()));
        device.setProjectId(projectId);
        device.setLaneId(lane.getId());
        device.setBrand(brand);
        // Older clients omit boardType when editing an existing camera.
        if (request.boardType() != null || !updating || brandChanged) {
            String board = Objects.toString(request.boardType(), "NONE");
            device.setBoardType(option(board, Set.of("HX","VZ","QY").contains(brand) ? Set.of("NONE","S100","FK") : Set.of("NONE"), "板卡"));
        }
        String password = request.cameraPassword();
        if (Boolean.TRUE.equals(request.clearCameraPassword())) {
            device.setCameraSecret(new byte[0]);
        } else if (password != null && !password.isEmpty()) {
            if (!"HX".equals(brand) || password.isBlank() || password.length() > 128) {
                throw CatalogErrors.invalid("请填写有效的华夏相机密码，最多 128 个字符");
            }
            device.setCameraSecret(cameraSecrets.seal(scope.tenantId(), projectId, request.code(), password));
        } else if (identityChanged
                && device.getCameraSecret() != null && device.getCameraSecret().length > 0) {
            device.setCameraSecret(cameraSecrets.rebind(device.getCameraSecret(), scope.tenantId(),
                    sourceProject, device.getCode(), projectId, request.code()));
        } else {
            // MyBatis skips null fields on update, preserving even a concurrent password change.
            device.setCameraSecret(null);
        }
        // MyBatis skips an omitted field on update. An explicit empty string clears it.
        device.setWebrtcUrl(request.webrtcUrl() == null ? null : playbackUrl(request.webrtcUrl()));
        device.setModel(Objects.toString(request.model(), ""));
        String version = request.protocolVersion();
        if (brandChanged || version == null || version.isBlank()) version = "1.0";
        device.setProtocolVersion("QY".equals(brand) ? "4.23" : "HX".equals(brand) ? "1.21" : "VZ".equals(brand) ? "1.0" : version);
        device.setFirmwareVersion(Objects.toString(request.firmwareVersion(), ""));
        device.setPosition(option(request.position(), Set.of("PRIMARY", "AUXILIARY"), "相机位置"));
        if (Set.of("HX","VZ","QY").contains(brand) || !updating || brandChanged || !device.getCode().equals(request.code())) {
            device.setClientId(request.code());
        }
        return persist(devices, device, request, scope);
    }

    private long requireProject(Long projectId, ProjectAccess.Scope scope) {
        scope.require(projectId);
        return lock(projects, projectId, scope).getId();
    }

    private <T extends CatalogDO> T lookup(BaseMapperX<T> mapper, Long id, ProjectAccess.Scope scope) {
        return lookup(mapper, id, scope, false);
    }

    // Serialize child registration with removal of the same parent.
    private <T extends CatalogDO> T lock(BaseMapperX<T> mapper, Long id, ProjectAccess.Scope scope) {
        return lookup(mapper, id, scope, true);
    }

    private <T extends CatalogDO> T lookup(BaseMapperX<T> mapper, Long id, ProjectAccess.Scope scope, boolean lock) {
        if (id == null) {
            throw CatalogErrors.invalid("请填写关联资料编号");
        }
        T item = mapper.selectOne(new QueryWrapper<T>().eq("id", id).eq("tenant_id", scope.tenantId()).last(lock, "FOR UPDATE"));
        if (item == null) {
            throw CatalogErrors.notFound();
        }
        return item;
    }

    private <T extends CatalogDO> Long persist(BaseMapperX<T> mapper, T item, CatalogSaveReqVO request,
            ProjectAccess.Scope scope) {
        item.setTenantId(scope.tenantId());
        if (!(item instanceof ProjectDO)) item.setCode(request.code());
        item.setName(request.name().trim());
        item.setEnabled(request.enabled());
        if (item.getId() == null) {
            mapper.insert(item);
        } else {
            mapper.updateById(item);
        }
        return item.getId();
    }

    private void requireSameParent(Object expected, Object provided) {
        if (!Objects.equals(expected, provided)) {
            throw CatalogErrors.invalid("关联资料或设备身份与已登记信息不一致");
        }
    }

    private String required(String value, String label) {
        if (value == null || value.isBlank()) {
            throw CatalogErrors.invalid("请填写" + label);
        }
        return value.trim();
    }

    private String option(String value, Set<String> allowed, String label) {
        if (value == null || !allowed.contains(value)) {
            throw CatalogErrors.invalid("请选择有效的" + label);
        }
        return value;
    }

    static String playbackUrl(String raw) {
        String url = raw.strip();
        if (url.isEmpty()) return "";
        if (url.length() > 2048) throw CatalogErrors.invalid("WebRTC 视频播放链接不能超过 2048 个字符");
        try {
            var uri = java.net.URI.create(url);
            if (uri.getScheme() != null && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getPort() != 0 && uri.getPort() <= 65535
                    && Set.of("http","https","webrtc","webrtcs","ws","wss").contains(uri.getScheme().toLowerCase(java.util.Locale.ROOT))) {
                return url;
            }
        } catch (IllegalArgumentException ignored) {
            // Never include the URL or its query parameters in validation errors.
        }
        throw CatalogErrors.invalid("请输入完整的 WebRTC、HTTP(S) 或 WS(S) 播放链接，地址中不能包含用户名或密码");
    }

    private CatalogRespVO response(CatalogDO item) {
        return response(item, false);
    }

    private CatalogRespVO response(CatalogDO item, boolean detail) {
        CatalogRespVO.CatalogRespVOBuilder view = CatalogRespVO.builder()
                .id(item.getId()).code(item.getCode()).name(item.getName()).enabled(item.getEnabled());
        switch (item) {
            case ProjectDO project -> view.ownerProjectId(project.getOwnerProjectId()).capacity(project.getCapacity()).timezone(project.getTimezone())
                    .address(project.getAddress()).latitude(project.getLatitude()).longitude(project.getLongitude());
            case AreaDO area -> view.projectId(area.getProjectId()).capacity(area.getCapacity()).areaKind(area.getAreaKind());
            case LaneDO lane -> view.projectId(lane.getProjectId()).areaId(lane.getAreaId()).direction(lane.getDirection()).ossServiceId(lane.getOssServiceId());
            case DeviceDO device -> view.projectId(device.getProjectId()).laneId(device.getLaneId())
                    .webrtcUrl(detail ? device.getWebrtcUrl() : null)
                    .brand(device.getBrand()).boardType(device.getBoardType()).model(device.getModel()).protocolVersion(device.getProtocolVersion())
                    .firmwareVersion(device.getFirmwareVersion()).position(device.getPosition()).clientId(device.getClientId())
                    .cameraPasswordSet(device.getCameraSecret() != null && device.getCameraSecret().length > 0)
                    .online(device.getOnline()).lastHeartbeat(device.getLastHeartbeat())
                    .lastRecognition(device.getLastRecognition());
            default -> throw new IllegalStateException("Unknown parking catalog record");
        }
        return view.build();
    }
}
