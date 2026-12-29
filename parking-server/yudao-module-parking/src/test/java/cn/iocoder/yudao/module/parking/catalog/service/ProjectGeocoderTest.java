package cn.iocoder.yudao.module.parking.catalog.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class ProjectGeocoderTest {
    @Test
    void acceptsCoordinatesInLatitudeLongitudeOrder() {
        BigDecimal latitude = new BigDecimal("22.54310000");
        BigDecimal longitude = new BigDecimal("114.05790000");
        ProjectGeocoder.validate(latitude, longitude);
        assertThrows(ServiceException.class, () -> ProjectGeocoder.validate(longitude, latitude));
        assertThrows(ServiceException.class, () -> ProjectGeocoder.validate(null, longitude));
        assertThrows(ServiceException.class, () -> ProjectGeocoder.validate(latitude, new BigDecimal("180.001")));
        assertThrows(ServiceException.class, () -> new ProjectGeocoder("").address(latitude, longitude));
    }

    @Test
    void readsProviderAddressOnlyOnSuccess() {
        assertEquals("测试地址", ProjectGeocoder.parse("""
                {"status":0,"result":{"address":"测试地址"}}
                """));
        assertThrows(ServiceException.class, () -> ProjectGeocoder.parse("{\"status\":310}"));
        assertThrows(ServiceException.class, () -> ProjectGeocoder.parse("{\"status\":0}"));
    }
}
