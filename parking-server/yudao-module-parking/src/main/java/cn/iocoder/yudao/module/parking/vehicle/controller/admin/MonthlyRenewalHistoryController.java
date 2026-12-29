package cn.iocoder.yudao.module.parking.vehicle.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.vehicle.MonthlyRenewalHistory;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/parking/monthly-renewal")
@RequiredArgsConstructor
public class MonthlyRenewalHistoryController {
    private final MonthlyRenewalHistory history;

    @GetMapping("/page")
    @PreAuthorize("@ss.hasPermission('parking:monthly-renewal:query')")
    public CommonResult<PageResult<MonthlyRenewalHistory.Entry>> page(
            @Valid @ModelAttribute MonthlyRenewalHistory.Filter filter, @Valid PageParam page) {
        return CommonResult.success(history.page(filter,page));
    }

    @GetMapping("/export")
    @PreAuthorize("@ss.hasPermission('parking:monthly-renewal:export')")
    public ResponseEntity<byte[]> export(@Valid @ModelAttribute MonthlyRenewalHistory.Filter filter) {
        return ResponseEntity.ok()
                .header("Cache-Control","no-store")
                .header("Content-Disposition","attachment; filename=monthly-renewals.xlsx")
                .header("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(history.export(filter));
    }
}
