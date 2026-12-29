package cn.iocoder.yudao.module.parking.monitor.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.payment.DeskChargeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class DeskChargeController {
    private final DeskChargeService service;

    @PostMapping("/parking/workbench/charge")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query') && @ss.hasPermission('parking:order:query')"
        + " && @ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:gate:open')"
        + " && (#form.action().name() == 'REPLAY'"
        + " || ((#form.action().name() == 'CASH' || #form.action().name() == 'CANCEL') && @ss.hasPermission('parking:workbench:cash'))"
        + " || ((#form.action().name() == 'WAIVE' || #form.action().name() == 'CANCEL') && @ss.hasPermission('parking:workbench:waive')))")
    public CommonResult<String> charge(@Valid @RequestBody DeskChargeService.Request form) {
        return CommonResult.success(service.handle(form));
    }
}
