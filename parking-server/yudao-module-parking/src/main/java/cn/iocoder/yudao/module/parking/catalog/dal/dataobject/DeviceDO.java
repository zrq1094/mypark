package cn.iocoder.yudao.module.parking.catalog.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("park_device")
public class DeviceDO extends CatalogDO {
    private Long projectId;
    private Long laneId;
    private String brand;
    private String boardType;
    @lombok.ToString.Exclude
    private String webrtcUrl;
    private String model;
    private String protocolVersion;
    private String firmwareVersion;
    private String position;
    private String clientId;
    @lombok.ToString.Exclude
    @com.fasterxml.jackson.annotation.JsonIgnore
    private byte[] cameraSecret;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Boolean online;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime lastHeartbeat;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime lastRecognition;
}
