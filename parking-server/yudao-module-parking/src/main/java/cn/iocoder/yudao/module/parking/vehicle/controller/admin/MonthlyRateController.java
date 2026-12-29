package cn.iocoder.yudao.module.parking.vehicle.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.vehicle.MonthlyRateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/monthly-rate")
@RequiredArgsConstructor
public class MonthlyRateController {
    private final MonthlyRateService service;

    @GetMapping("/list")
    @PreAuthorize("@ss.hasAnyPermissions('parking:monthly-rate:query','parking:vehicle:write')")
    public CommonResult<List<MonthlyRateService.Rate>> list(@RequestParam @Positive long projectId) {
        return success(service.list(projectId));
    }

    @PutMapping("/save")
    @PreAuthorize("@ss.hasPermission('parking:monthly-rate:write')")
    public CommonResult<Boolean> save(@Valid @RequestBody MonthlyRateService.Prices prices) {
        service.save(prices);
        return success(true);
    }

    @PostMapping("/quote")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<MonthlyRateService.Quote> quote(@Valid @RequestBody MonthlyRateService.Selection selection) {
        return success(service.quote(selection));
    }
}
