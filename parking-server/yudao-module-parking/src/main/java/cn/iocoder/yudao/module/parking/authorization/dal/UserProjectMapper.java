package cn.iocoder.yudao.module.parking.authorization.dal;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;

@Mapper
public interface UserProjectMapper extends BaseMapperX<UserProjectDO> {
    @Delete("DELETE FROM park_user_project WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND project_id = #{projectId}")
    int revoke(@Param("tenantId") long tenantId, @Param("userId") long userId, @Param("projectId") long projectId);
}
