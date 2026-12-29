package cn.iocoder.yudao.module.parking.catalog.controller.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class CatalogPageReqVO extends PageParam {
    private Long projectId;
    private Long areaId;
    private Long laneId;
    private Boolean enabled;
    @Size(max = 128)
    private String name;
}
