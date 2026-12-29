package cn.iocoder.yudao.module.parking.authorization.service;

import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.parking.authorization.dal.UserProjectDO;
import cn.iocoder.yudao.module.parking.authorization.dal.UserProjectMapper;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ProjectGrantService {
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final AdminUserApi users;
    private final UserProjectMapper grants;

    public List<Long> list(long userId) {
        ProjectAccess.Scope scope = access.current();
        scope.requireTenantAdministrator();
        requireUser(userId);
        return grants.selectList(new LambdaQueryWrapper<UserProjectDO>()
                .eq(UserProjectDO::getTenantId, scope.tenantId())
                .eq(UserProjectDO::getUserId, userId)).stream().map(UserProjectDO::getProjectId).toList();
    }

    public void change(long userId, long projectId, boolean enabled) {
        ProjectAccess.Scope scope = access.current();
        scope.requireTenantAdministrator();
        requireUser(userId);
        catalog.scopedProject(projectId, scope);
        if (!enabled) {
            grants.revoke(scope.tenantId(), userId, projectId);
            return;
        }
        UserProjectDO grant = new UserProjectDO();
        grant.setTenantId(scope.tenantId());
        grant.setUserId(userId);
        grant.setProjectId(projectId);
        try {
            grants.insert(grant);
        } catch (DuplicateKeyException ignored) {
            // An identical active grant already exists.
        }
    }

    private void requireUser(long userId) {
        if (users.getUser(userId) == null) {
            throw CatalogErrors.invalid("当前项目不存在该用户");
        }
    }
}
