package cn.iocoder.yudao.module.parking.vehicle.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.vehicle.VehicleTypeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/vehicle-type")
@RequiredArgsConstructor
public class VehicleTypeController {
    private final VehicleTypeService service;

    @GetMapping("/list")
    @PreAuthorize("@ss.hasAnyPermissions('parking:vehicle-type:query','parking:vehicle:query')")
    public CommonResult<VehicleTypeService.Options> list() {
        return success(service.list());
    }

    @GetMapping("/fee-options")
    @PreAuthorize("@ss.hasPermission('parking:vehicle-type:query')")
    public CommonResult<VehicleTypeService.RateOptions> feeOptions() {
        return success(service.feeOptions());
    }

    @PostMapping("/create")
    @PreAuthorize("@ss.hasPermission('parking:vehicle-type:create')")
    public CommonResult<Long> create(@Valid @RequestBody VehicleTypeService.Form form) {
        return success(service.save(form, false));
    }

    @PutMapping("/update")
    @PreAuthorize("@ss.hasPermission('parking:vehicle-type:update')")
    public CommonResult<Long> update(@Valid @RequestBody VehicleTypeService.Form form) {
        return success(service.save(form, true));
    }

    @DeleteMapping("/delete")
    @PreAuthorize("@ss.hasPermission('parking:vehicle-type:delete')")
    public CommonResult<Boolean> delete(@RequestParam long id) {
        service.delete(id);
        return success(true);
    }
}
