package cn.iocoder.yudao.module.parking.catalog;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogSaveReqVO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.AreaDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.LaneDO;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.ProjectDO;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.*;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import org.junit.jupiter.api.Test;

import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.DeviceDO;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogFieldsTest {
    private final ProjectAccess access = mock(ProjectAccess.class);
    private final TenantService directory = mock(TenantService.class);
    private final ProjectMapper projects = mock(ProjectMapper.class);
    private final AreaMapper areas = mock(AreaMapper.class);
    private final LaneMapper lanes = mock(LaneMapper.class);
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final CatalogService service = new CatalogService(access, directory, projects, areas,
            lanes, devices, null);

    @Test
    void invalidLaneCodeRejectedBeforeLookup() {
        var request = form();
        when(request.code()).thenReturn("IN-1");
        assertThrows(ServiceException.class, () -> service.save(CatalogType.LANE, request, false));
        verifyNoInteractions(projects, lanes);
    }

    @Test
    void projectCollisionRetriesWithAnotherNumber() {
        var request = form();
        when(request.ownerProjectId()).thenReturn(1L);
        when(request.code()).thenReturn(null);
        var seen = new java.util.HashSet<String>();
        when(projects.insert(any(ProjectDO.class))).thenAnswer(call -> {
            ProjectDO row = call.getArgument(0);
            assertTrue(row.getCode().matches("[1-9][0-9]{3}"));
            assertTrue(seen.add(row.getCode()));
            if (seen.size() == 1) throw new org.springframework.dao.DuplicateKeyException("collision");
            row.setId(123L);
            return 1;
        });
        assertEquals(123L, service.save(CatalogType.PROJECT, request, false));
        assertEquals(2, seen.size());
    }

    @Test
    void devicePageResolvesLaneNamesWithinProject() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, true, Set.of()));
        var request = new cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogPageReqVO();
        var first = new DeviceDO();
        first.setProjectId(4L);
        first.setLaneId(7L);
        var other = new DeviceDO();
        other.setProjectId(5L);
        other.setLaneId(7L);
        when(devices.selectPage(eq(request), any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class)))
                .thenReturn(new cn.iocoder.yudao.framework.common.pojo.PageResult<>(java.util.List.of(first, other), 2L));
        var lane = new LaneDO();
        lane.setId(7L);
        lane.setProjectId(4L);
        lane.setName("北门入口");
        when(lanes.selectList(any())).thenReturn(java.util.List.of(lane));
        var rows = service.page(CatalogType.DEVICE, request).getList();
        assertEquals("北门入口", rows.get(0).laneName());
        assertNull(rows.get(1).laneName());
        verify(lanes).selectList(any());
    }

    @Test
    void deviceReassignmentChecksBothProjectsAndResetsBrandFields() {
        var request = form();
        when(request.id()).thenReturn(10L);
        when(request.projectId()).thenReturn(4L);
        when(request.laneId()).thenReturn(8L);
        when(request.brand()).thenReturn("GENERIC");
        when(request.protocolVersion()).thenReturn("1.21");
        when(request.position()).thenReturn("PRIMARY");
        var target = new ProjectDO();
        target.setId(4L);
        when(projects.selectOne(any())).thenReturn(target);
        var lane = new LaneDO();
        lane.setId(8L);
        lane.setProjectId(3L);
        when(lanes.selectOne(any())).thenReturn(lane);
        var row = new DeviceDO();
        row.setId(10L);
        row.setProjectId(3L);
        row.setLaneId(7L);
        row.setBrand("HX");
        row.setCode("HX001");
        row.setBoardType("S100");
        when(devices.selectOne(any())).thenReturn(row);
        assertThrows(ServiceException.class, () -> service.save(CatalogType.DEVICE, request, true));
        lane.setProjectId(4L);
        for (long allowed : new long[]{3L, 4L}) {
            when(access.current()).thenReturn(new ProjectAccess.Scope(1, false, Set.of(allowed)));
            assertThrows(ServiceException.class, () -> service.save(CatalogType.DEVICE, request, true));
        }
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, false, Set.of(3L,4L)));
        assertEquals(10L, service.save(CatalogType.DEVICE, request, true));
        assertEquals(4L, row.getProjectId());
        assertEquals(8L, row.getLaneId());
        assertEquals("GENERIC", row.getBrand());
        assertEquals("NONE", row.getBoardType());
        assertEquals("1.0", row.getProtocolVersion());
        verify(devices).updateById(row);
    }

    private CatalogSaveReqVO form() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, true, Set.of()));
        var form = mock(CatalogSaveReqVO.class);
        when(form.code()).thenReturn("007");
        when(form.capacity()).thenReturn(25L);
        when(form.name()).thenReturn("测试");
        return form;
    }

    @Test
    void ownerSelectionRequiresPermissionAndKeepsTenant() {
        var request = form();
        when(request.ownerProjectId()).thenReturn(2L);
        assertThrows(ServiceException.class, () -> service.save(CatalogType.PROJECT, request, false));
        when(access.canChooseProject()).thenReturn(true);
        service.save(CatalogType.PROJECT, request, false);
        verify(directory).validTenant(2L);
        verify(projects).insert(argThat((ProjectDO p) -> p.getCode().matches("[1-9][0-9]{3}") && p.getTenantId() == 1L && p.getOwnerProjectId() == 2L));
    }

    @Test
    void laneMoveChecksBothProjectsAndTargetArea() {
        var request = form();
        when(request.id()).thenReturn(9L);
        when(request.projectId()).thenReturn(4L);
        when(request.areaId()).thenReturn(12L);
        when(request.direction()).thenReturn("EXIT");
        var target = new ProjectDO();
        target.setId(4L);
        when(projects.selectOne(any())).thenReturn(target);
        var area = new AreaDO();
        area.setId(12L);
        area.setProjectId(3L);
        when(areas.selectOne(any())).thenReturn(area);
        var lane = new LaneDO();
        lane.setId(9L);
        lane.setAreaId(11L);
        lane.setProjectId(3L);
        lane.setDirection("ENTRY");
        when(lanes.selectOne(any())).thenReturn(lane);
        assertThrows(ServiceException.class, () -> service.save(CatalogType.LANE, request, true));
        area.setProjectId(4L);
        for (long allowed : new long[]{3L, 4L}) {
            when(access.current()).thenReturn(new ProjectAccess.Scope(1, false, Set.of(allowed)));
            assertThrows(ServiceException.class, () -> service.save(CatalogType.LANE, request, true));
        }
        verify(lanes, never()).moveRules(anyLong(), anyLong(), anyLong(), anyLong());
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, false, Set.of(3L, 4L)));
        assertEquals(9L, service.save(CatalogType.LANE, request, true));
        verify(lanes).moveRules(1, 9, 3, 4);
        verify(lanes).updateById(lane);
        assertEquals(4L, lane.getProjectId());
        assertEquals(12L, lane.getAreaId());
        assertEquals("EXIT", lane.getDirection());
        when(request.ossServiceId()).thenReturn(7L);
        assertThrows(ServiceException.class, () -> service.save(CatalogType.LANE, request, true));
        when(lanes.enabledOss(1L,7L)).thenReturn(7L);
        service.save(CatalogType.LANE, request, true);
        assertEquals(7L, lane.getOssServiceId());
        when(request.ossServiceId()).thenReturn(null);
        service.save(CatalogType.LANE, request, true);
        assertEquals(7L, lane.getOssServiceId());
        when(request.ossServiceId()).thenReturn(0L);
        service.save(CatalogType.LANE, request, true);
        assertNull(lane.getOssServiceId());
    }

    @Test
    void boardSelectionRoundTrip() {
        var request = form();
        when(request.projectId()).thenReturn(4L);
        when(request.laneId()).thenReturn(7L);
        when(request.brand()).thenReturn("HX");
        when(request.code()).thenReturn("HX001");

        when(request.position()).thenReturn("PRIMARY");
        var project = new ProjectDO();
        project.setId(4L);
        when(projects.selectOne(any())).thenReturn(project);
        var lane = new LaneDO();
        lane.setId(7L);
        lane.setProjectId(4L);
        when(lanes.selectOne(any())).thenReturn(lane);
        when(request.boardType()).thenReturn("S100");
        String url = "webrtc://media.example.com:8443/live/hx01?stream=cam&token=a%2Bb";
        when(request.webrtcUrl()).thenReturn("  " + url + "  ");
        service.save(CatalogType.DEVICE,request,false);
        var capture = org.mockito.ArgumentCaptor.forClass(DeviceDO.class);
        verify(devices).insert(capture.capture());
        var row = capture.getValue();
        assertEquals("1.21", row.getProtocolVersion());
        assertEquals("HX001", row.getClientId());
        when(request.code()).thenReturn("HX002");
        row.setId(10L);
        when(devices.selectOne(any())).thenReturn(row);
        assertEquals("S100",service.get(CatalogType.DEVICE,10L).boardType());
        assertEquals(url,service.get(CatalogType.DEVICE,10L).webrtcUrl());
        when(request.id()).thenReturn(10L);
        when(request.webrtcUrl()).thenReturn("https://media.example.com/whep?app=live&stream=test");
        service.save(CatalogType.DEVICE,request,true);
        assertEquals("HX002", row.getCode());
        assertEquals("HX002", row.getClientId());
        assertEquals(request.webrtcUrl(),service.get(CatalogType.DEVICE,10L).webrtcUrl());
        when(request.webrtcUrl()).thenReturn(" ");
        service.save(CatalogType.DEVICE,request,true);
        assertEquals("",row.getWebrtcUrl());
        for (String bad : new String[]{"javascript:alert(1)", "http://", "https://user:pass@localhost/test", "webrtc://server:99999/a", "wss://host/" + "x".repeat(2048)}) {
            when(request.webrtcUrl()).thenReturn(bad);
            assertThrows(ServiceException.class,()->service.save(CatalogType.DEVICE,request,true));
        }
        when(request.webrtcUrl()).thenReturn(null);
        when(request.id()).thenReturn(10L);
        when(request.boardType()).thenReturn(null);
        service.save(CatalogType.DEVICE,request,true);
        assertEquals("S100",row.getBoardType());
        when(request.boardType()).thenReturn("NONE");
        service.save(CatalogType.DEVICE,request,true);
        assertEquals("NONE",row.getBoardType());
        when(request.boardType()).thenReturn("UNKNOWN");
        assertThrows(ServiceException.class,()->service.save(CatalogType.DEVICE,request,true));
        when(request.brand()).thenReturn("SIMULATOR");
        when(request.boardType()).thenReturn("S100");
        assertThrows(ServiceException.class,()->service.save(CatalogType.DEVICE,request,false));
    }

    @Test
    void areaKindAndCapacity() {
        var request = form();
        when(request.projectId()).thenReturn(4L);
        var parent = new ProjectDO();
        parent.setId(4L);
        when(projects.selectOne(any())).thenReturn(parent);
        when(request.areaKind()).thenReturn("INVALID", "INNER");
        assertThrows(ServiceException.class, () -> service.save(CatalogType.AREA, request, false));
        service.save(CatalogType.AREA, request, false);
        verify(areas).insert(argThat((AreaDO a) -> a.getCapacity() == 25L && "INNER".equals(a.getAreaKind())));
    }
}
