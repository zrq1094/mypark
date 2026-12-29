package cn.iocoder.yudao.module.parking.catalog.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.LaneDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface LaneMapper extends BaseMapperX<LaneDO> {
    @org.apache.ibatis.annotations.Select("SELECT id FROM park_oss_service WHERE tenant_id=#{tenant} AND id=#{id} AND enabled=1 FOR SHARE")
    Long enabledOss(@Param("tenant") long tenant, @Param("id") long id);

    @Update("UPDATE park_lane_gate_rule SET project_id=#{target} WHERE tenant_id=#{tenant} AND project_id=#{source} AND lane_id=#{lane}")
    int moveRules(@Param("tenant") long tenant, @Param("lane") long lane,
                  @Param("source") long source, @Param("target") long target);
}
