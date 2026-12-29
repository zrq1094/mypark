package cn.iocoder.yudao.module.parking.catalog.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import java.time.LocalDateTime;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Builder(toBuilder = true)
public record CatalogRespVO(
        Long id, String code, String name, Boolean enabled, Long projectId, Long areaId, Long laneId, String laneName,
        Long ownerProjectId, String areaKind, Long capacity, String timezone, String address, java.math.BigDecimal latitude, java.math.BigDecimal longitude, String direction, String brand, String boardType, String model,
        String protocolVersion, String firmwareVersion, String position, String clientId,
        Boolean cameraPasswordSet, Boolean online, LocalDateTime lastHeartbeat, LocalDateTime lastRecognition, Long ossServiceId, String webrtcUrl) {
}
