package cn.iocoder.yudao.module.parking.authorization.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectGrantService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "停车项目权限")
@RestController
@RequestMapping("/parking/grant")
@RequiredArgsConstructor
@PreAuthorize("@ss.hasPermission('parking:grant:manage')")
public class ProjectGrantController {
    private final ProjectGrantService grants;

    @GetMapping("/list")
    public CommonResult<List<Long>> list(@RequestParam @Positive long userId) {
        return success(grants.list(userId));
    }

    @PutMapping("/change")
    public CommonResult<Boolean> change(@Valid @RequestBody GrantRequest request) {
        grants.change(request.userId(), request.projectId(), request.enabled());
        return success(true);
    }

    public record GrantRequest(@NotNull @Positive Long userId, @NotNull @Positive Long projectId,
                               @NotNull Boolean enabled) {}
}
