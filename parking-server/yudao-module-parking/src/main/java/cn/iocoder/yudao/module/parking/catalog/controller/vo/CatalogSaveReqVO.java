package cn.iocoder.yudao.module.parking.catalog.controller.vo;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CatalogSaveReqVO(
        Long id,
        Long projectId,
        Long ownerProjectId,
        @Size(max = 8) String areaKind,
        Long areaId,
        Long laneId,
        @Pattern(regexp = "[A-Za-z0-9_-]{0,64}") String code,
        @NotBlank @Size(max = 128) String name,
        @NotNull Boolean enabled,
        @Min(0) @Max(100000) Long capacity,
        @Size(max = 50) String timezone,
        @Size(max = 255) String address,
        java.math.BigDecimal latitude,
        java.math.BigDecimal longitude,
        Boolean clearCoordinates,
        @Size(max = 12) String direction,
        @Size(max = 24) String brand,
        @Size(max = 32) String boardType,
        @Size(max = 64) String model,
        @Size(max = 32) String protocolVersion,
        @Size(max = 64) String firmwareVersion,
        @Size(max = 12) String position,
        String clientId,
        @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
        String cameraPassword, Boolean clearCameraPassword, @Min(0) Long ossServiceId, String webrtcUrl) {
    @Override public String toString() { return "CatalogSaveReqVO[redacted]"; }
}
