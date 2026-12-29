package cn.iocoder.yudao.module.parking.catalog.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("park_lane")
public class LaneDO extends CatalogDO {
    private Long projectId;
    private Long areaId;
    private String direction;
    @com.baomidou.mybatisplus.annotation.TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private Long ossServiceId;
}
