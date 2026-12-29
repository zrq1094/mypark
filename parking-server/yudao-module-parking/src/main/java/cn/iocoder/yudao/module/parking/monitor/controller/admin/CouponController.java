package cn.iocoder.yudao.module.parking.monitor.controller.admin;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.payment.CouponService;
import cn.iocoder.yudao.module.parking.payment.MerchantService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/coupon")
@RequiredArgsConstructor
public class CouponController {
    private final CouponService service;
    private final MerchantService merchants;
    private static final String MANAGE="@ss.hasPermission('parking:merchant:manage')";
    @GetMapping("/merchants")
    @PreAuthorize(MANAGE)
    public CommonResult<?> merchants(@RequestParam long projectId){return success(merchants.list(projectId));}
    @GetMapping("/accounts")
    @PreAuthorize(MANAGE)
    public CommonResult<?> accounts(@RequestParam long projectId){return success(merchants.accounts(projectId));}
    @PostMapping("/merchant")
    @PreAuthorize(MANAGE)
    public CommonResult<?> save(@Valid @RequestBody MerchantService.Form form){return success(merchants.save(form));}
    @GetMapping("/mine")
    @PreAuthorize("@ss.hasPermission('parking:coupon:query')")
    public CommonResult<?> mine(@RequestParam long projectId){return success(merchants.mine(projectId).orElse(null));}
    private final cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService security;
    private static final String USE="@ss.hasPermission('parking:coupon:use') && @ss.hasPermission('parking:workbench:query') && @ss.hasPermission('parking:order:query')";
    @GetMapping("/list")
    @PreAuthorize("@ss.hasPermission('parking:coupon:query')")
    public CommonResult<?> list(@RequestParam long projectId) {
        return success(service.list(projectId,security.hasPermission("parking:coupon:manage")));
    }
    @PostMapping("/issue")
    @PreAuthorize("@ss.hasAnyPermissions('parking:coupon:issue','parking:merchant:issue')")
    public CommonResult<?> issue(@Valid @RequestBody CouponService.Issue form) {
        return success(service.issue(form,security.hasPermission("parking:coupon:issue")));
    }
    @PostMapping("/change")
    @PreAuthorize("@ss.hasPermission('parking:coupon:manage')")
    public CommonResult<?> change(@Valid @RequestBody CouponService.Change form) {
        return success(service.change(form));
    }
    @GetMapping("/options")
    @PreAuthorize(USE)
    public CommonResult<?> options(@RequestParam long projectId,@RequestParam String plate) {
        return success(service.options(projectId,plate));
    }
    @PostMapping("/preview")
    @PreAuthorize(USE)
    public CommonResult<?> preview(@Valid @RequestBody CouponService.Use form) {
        return success(service.preview(form));
    }
    @PostMapping("/apply")
    @PreAuthorize(USE)
    public CommonResult<?> apply(@Valid @RequestBody CouponService.Use form) {
        return success(service.apply(form));
    }
}
