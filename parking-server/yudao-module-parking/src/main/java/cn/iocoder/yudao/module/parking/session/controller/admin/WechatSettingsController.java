package cn.iocoder.yudao.module.parking.session.controller.admin;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.payment.WechatSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/parking/wechat-config")
@RequiredArgsConstructor
@PreAuthorize("@ss.hasPermission('parking:wechat:manage')")
public class WechatSettingsController {
    private final WechatSettings settings;

    @GetMapping
    public CommonResult<WechatSettings.View> get(@RequestParam long projectId) {
        return CommonResult.success(settings.get(projectId));
    }

    @PutMapping
    @ApiAccessLog(enable=false)
    public CommonResult<Boolean> save(@RequestParam long projectId,@RequestBody WechatSettings.Form form) {
        settings.save(projectId,form);
        return CommonResult.success(true);
    }
}
