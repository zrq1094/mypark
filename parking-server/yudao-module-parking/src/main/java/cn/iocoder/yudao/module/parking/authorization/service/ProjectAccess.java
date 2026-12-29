package cn.iocoder.yudao.module.parking.authorization.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.parking.authorization.dal.UserProjectDO;
import cn.iocoder.yudao.module.parking.authorization.dal.UserProjectMapper;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProjectAccess {
    private final PermissionApi permissionApi;
    private final UserProjectMapper grants;

    public boolean canChooseProject() {
        return permissionApi.hasAnyPermissions(SecurityFrameworkUtils.getLoginUserId(),
                "system:tenant:query", "system:tenant:visit");
    }

    public Scope current() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        if (userId == null) {
            throw CatalogErrors.scope();
        }
        return forUser(tenantId, userId);
    }

    public Scope forUser(long tenantId, long userId) {
        if (permissionApi.hasAnyRoles(userId, "super_admin", "park_company_admin")) {
            return new Scope(tenantId, true, Set.of());
        }
        Set<Long> projectIds = grants.selectList(new LambdaQueryWrapper<UserProjectDO>()
                .eq(UserProjectDO::getTenantId, tenantId)
                .eq(UserProjectDO::getUserId, userId)).stream()
                .map(UserProjectDO::getProjectId)
                .collect(Collectors.toUnmodifiableSet());
        return new Scope(tenantId, false, projectIds);
    }

    public record Scope(long tenantId, boolean unrestricted, Set<Long> projectIds) {
        public void require(Long projectId) {
            if (projectId == null || (!unrestricted && !projectIds.contains(projectId))) {
                throw CatalogErrors.scope();
            }
        }

        public void requireTenantAdministrator() {
            if (!unrestricted) {
                throw CatalogErrors.scope();
            }
        }
    }
}
