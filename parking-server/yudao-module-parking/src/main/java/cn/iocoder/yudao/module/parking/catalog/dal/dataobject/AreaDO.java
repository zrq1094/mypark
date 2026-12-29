package cn.iocoder.yudao.module.parking.catalog.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("park_area")
public class AreaDO extends CatalogDO {
    private Long projectId;
    private Long capacity;
    private String areaKind;
}
