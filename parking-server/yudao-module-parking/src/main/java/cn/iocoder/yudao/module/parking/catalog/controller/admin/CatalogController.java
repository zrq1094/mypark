package cn.iocoder.yudao.module.parking.catalog.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogPageReqVO;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogRespVO;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogSaveReqVO;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "停车资料")
@RestController
@RequestMapping("/parking")
@RequiredArgsConstructor
public class CatalogController {
    private final CatalogService catalog;
    private final cn.iocoder.yudao.module.parking.payment.WechatSettings wechat;
    private final cn.iocoder.yudao.module.parking.catalog.service.ProjectGeocoder geocoder;

    private final ProjectSettingsService settings;

    @GetMapping("/project/settings")
    @PreAuthorize("@ss.hasPermission('parking:project:query')")
    public CommonResult<ProjectSettingsService.Settings> settings(@RequestParam long projectId) {
        return success(settings.get(projectId));
    }

    @GetMapping("/project/inner-settings")
    @PreAuthorize("@ss.hasPermission('parking:project:query')")
    public CommonResult<ProjectSettingsService.InnerSettings> innerSettings(@RequestParam long projectId) {
        return success(settings.inner(projectId));
    }

    @PutMapping("/project/settings")
    @PreAuthorize("@ss.hasPermission('parking:project:update')")
    public CommonResult<Boolean> saveSetting(@Valid @RequestBody ProjectSettingsService.Change change) {
        settings.save(change);
        return success(true);
    }

    @PostMapping("/vehicle/debt-notice")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<List<ProjectSettingsService.Debt>> debts(@Valid @RequestBody ProjectSettingsService.Lookup query) {
        return success(settings.debts(query));
    }

    @GetMapping("/lane/qr-base")
    @PreAuthorize("@ss.hasPermission('parking:lane:query')")
    public CommonResult<String> qrBase(@RequestParam long projectId,@RequestParam long laneId) {
        return success(wechat.link(projectId,laneId));
    }

    @GetMapping("/project/reverse-geocode")
    @PreAuthorize("@ss.hasAnyPermissions('parking:project:create', 'parking:project:update')")
    public CommonResult<String> address(@RequestParam java.math.BigDecimal latitude,
                                        @RequestParam java.math.BigDecimal longitude) {
        return success(geocoder.address(latitude, longitude));
    }

    @GetMapping("/{type:project|area|lane|device}/page")
    @PreAuthorize("@ss.hasPermission('parking:' + #type + ':query')")
    public CommonResult<PageResult<CatalogRespVO>> page(@PathVariable String type, @Valid CatalogPageReqVO request) {
        return success(catalog.page(CatalogType.fromPath(type), request));
    }

    @GetMapping("/project/owners")
    @PreAuthorize("@ss.hasPermission('parking:project:query')")
    public CommonResult<List<CatalogService.Owner>> owners() {
        return success(catalog.ownerOptions());
    }

    @GetMapping("/project/options")
    @PreAuthorize("@ss.hasAnyPermissions('parking:project:query','parking:wechat:manage','parking:coupon:query')")
    public CommonResult<List<CatalogRespVO>> options() {
        return success(catalog.projectOptions());
    }

    @GetMapping("/{type:project|area|lane|device}/get")
    @PreAuthorize("@ss.hasPermission('parking:' + #type + ':query')")
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(responseEnable = false)
    public CommonResult<CatalogRespVO> get(@PathVariable String type, @RequestParam long id) {
        return success(catalog.get(CatalogType.fromPath(type), id));
    }

    @PostMapping("/{type:project|area|lane|device}/create")
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(sanitizeKeys = {"cameraPassword", "webrtcUrl"})
    @PreAuthorize("@ss.hasPermission('parking:' + #type + ':create')")
    public CommonResult<Long> create(@PathVariable String type, @Valid @RequestBody CatalogSaveReqVO request) {
        return success(catalog.save(CatalogType.fromPath(type), request, false));
    }

    @PutMapping("/{type:project|area|lane|device}/update")
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(sanitizeKeys = {"cameraPassword", "webrtcUrl"})
    @PreAuthorize("@ss.hasPermission('parking:' + #type + ':update')")
    public CommonResult<Boolean> update(@PathVariable String type, @Valid @RequestBody CatalogSaveReqVO request) {
        catalog.save(CatalogType.fromPath(type), request, true);
        return success(true);
    }

    @DeleteMapping("/{type:project|area|lane|device}/delete")
    @PreAuthorize("@ss.hasPermission('parking:' + #type + ':delete')")
    public CommonResult<Boolean> delete(@PathVariable String type, @RequestParam long id) {
        catalog.delete(CatalogType.fromPath(type), id);
        return success(true);
    }
}
