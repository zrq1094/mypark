package cn.iocoder.yudao.module.parking.catalog;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.*;
import cn.iocoder.yudao.module.parking.catalog.dal.mysql.*;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import org.junit.jupiter.api.Test;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogDeleteTest {
    final ProjectAccess access = mock(ProjectAccess.class);
    final ProjectMapper projects = mock(ProjectMapper.class);
    final AreaMapper areas = mock(AreaMapper.class);
    final LaneMapper lanes = mock(LaneMapper.class);
    final DeviceMapper devices = mock(DeviceMapper.class);
    final CatalogService service = new CatalogService(access, mock(cn.iocoder.yudao.module.system.service.tenant.TenantService.class), projects, areas, lanes, devices, null);

    @Test
    void deleteOnlyFromLeavesUp() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, true, Set.of()));
        AreaDO area = new AreaDO();
        LaneDO lane = new LaneDO();
        DeviceDO device = new DeviceDO();
        area.setProjectId(1L);
        lane.setProjectId(1L);
        device.setProjectId(1L);
        when(projects.selectOne(any())).thenReturn(new ProjectDO());
        when(areas.selectOne(any())).thenReturn(area);
        when(lanes.selectOne(any())).thenReturn(lane);
        when(devices.selectOne(any())).thenReturn(device);
        for (CatalogType type : new CatalogType[]{CatalogType.PROJECT, CatalogType.AREA, CatalogType.LANE}) {
            assertThrows(ServiceException.class, () -> service.delete(type, 1L));
        }
        verify(projects, never()).delete(any());
        verify(areas, never()).delete(any());
        verify(lanes, never()).delete(any());
        when(devices.delete(any())).thenReturn(1);
        when(lanes.delete(any())).thenReturn(1);
        when(areas.delete(any())).thenReturn(1);
        when(projects.delete(any())).thenReturn(1);
        service.delete(CatalogType.DEVICE, 1L);
        when(devices.selectOne(any())).thenReturn(null);
        service.delete(CatalogType.LANE, 1L);
        when(lanes.selectOne(any())).thenReturn(null);
        service.delete(CatalogType.AREA, 1L);
        when(areas.selectOne(any())).thenReturn(null);
        service.delete(CatalogType.PROJECT, 1L);
        verify(projects).delete(any());
        verify(areas).delete(any());
        verify(lanes).delete(any());
        verify(devices).delete(any());
    }

    @Test
    void denyOtherProjectAndNonAdminProjectRemoval() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1, false, Set.of(1L)));
        DeviceDO device = new DeviceDO();
        device.setProjectId(2L);
        when(devices.selectOne(any())).thenReturn(device);
        assertEquals(403, assertThrows(ServiceException.class, () -> service.delete(CatalogType.DEVICE, 1)).getCode());
        assertEquals(403, assertThrows(ServiceException.class, () -> service.delete(CatalogType.PROJECT, 1)).getCode());
        verify(devices, never()).delete(any());
        verifyNoInteractions(projects);
    }
}
