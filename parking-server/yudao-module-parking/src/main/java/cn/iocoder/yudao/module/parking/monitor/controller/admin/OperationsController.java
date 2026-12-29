package cn.iocoder.yudao.module.parking.monitor.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.monitor.OperationsService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking")
@RequiredArgsConstructor
@Tag(name = "停车运营监控")
public class OperationsController {
    private final OperationsService operations;
    private final cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService security;

    @GetMapping("/dashboard/overview")
    @PreAuthorize("@ss.hasPermission('parking:dashboard:query')")
    public CommonResult<OperationsService.Overview> overview(@RequestParam(required = false) @Positive Long projectId) {
        return success(operations.overview(projectId));
    }

    @GetMapping({"/dashboard/revenue-trend", "/dashboard/traffic-trend"})
    @PreAuthorize("@ss.hasPermission('parking:dashboard:query')")
    public CommonResult<List<OperationsService.Trend>> trend(@RequestParam(required = false) @Positive Long projectId) {
        return success(operations.overview(projectId).trend());
    }

    @PostMapping("/workbench/popup-timeout")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query')")
    public CommonResult<Boolean> popupTimeout(@RequestParam long projectId, @RequestParam long passageId) {
        operations.popupTimeout(projectId, passageId);
        return success(true);
    }

    @GetMapping("/workbench/snapshot")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query')")
    public CommonResult<OperationsService.WorkbenchSnapshot> snapshot(@RequestParam @Positive long projectId) {
        return success(operations.snapshot(projectId, security.hasPermission("parking:passage:query")));
    }

    @GetMapping("/workbench/lanes")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query')")
    public CommonResult<List<Map<String, Object>>> workbench(@RequestParam @Positive long projectId) {
        return success(operations.workbench(projectId, security.hasPermission("parking:passage:query")));
    }
}
