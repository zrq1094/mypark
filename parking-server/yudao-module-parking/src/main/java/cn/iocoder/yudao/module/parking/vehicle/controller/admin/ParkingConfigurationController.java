package cn.iocoder.yudao.module.parking.vehicle.controller.admin;

import cn.iocoder.yudao.module.parking.vehicle.MonthlyFilter;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.vehicle.ParkingConfigurationService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.vehicle.MonthlyRenewalService;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.vehicle.MonthlyImportService;
import cn.iocoder.yudao.module.parking.vehicle.MonthlyExportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import cn.iocoder.yudao.module.parking.vehicle.ParkingConfigurationService.MonthlyForm;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking")
@Tag(name = "停车车辆与计费规则")
@RequiredArgsConstructor
public class ParkingConfigurationController {
    private static final String PLATE = "[\\p{L}\\p{N}-]{2,24}";
    private final ParkingConfigurationService service;
    private final MonthlyImportService monthlyImport;
    private final MonthlyExportService monthlyExport;
    private final MonthlyRenewalService renewals;

    @PostMapping("/vehicle/monthly/renew-preview")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<MonthlyRenewalService.Result> preview(@Valid @RequestBody MonthlyRenewalService.Request form) {
        return success(renewals.preview(form));
    }

    @PostMapping("/vehicle/monthly/renew")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<MonthlyRenewalService.Result> renew(@Valid @RequestBody MonthlyRenewalService.Request form) {
        return success(renewals.renew(form,SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/vehicle/monthly/export")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public ResponseEntity<byte[]> exportMonthly(@RequestParam @Positive long projectId,
            @RequestParam(required=false) @Size(max=24) String plate, @Valid @ModelAttribute MonthlyFilter filter) {
        return ResponseEntity.ok()
                .header("Cache-Control","no-store")
                .header("Content-Disposition","attachment; filename=monthly-vehicles.xlsx")
                .header("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(monthlyExport.export(projectId,plate,filter));
    }

    @GetMapping("/vehicle/monthly/import-template")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public ResponseEntity<byte[]> template(@RequestParam @Positive long projectId) {
        return ResponseEntity.ok()
                .header("Content-Disposition","attachment; filename=monthly.xlsx")
                .header("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(monthlyImport.template(projectId));
    }

    @PostMapping("/vehicle/monthly/import")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<MonthlyImportService.Result> importMonthly(@RequestParam @Positive long projectId,
            @RequestParam MultipartFile file, @RequestParam(defaultValue="true") boolean preview) {
        return success(monthlyImport.process(projectId,file,preview));
    }

    @PostMapping("/vehicle/listed/create")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Long> create(@Valid @RequestBody VehicleForm form) {
        return success(service.saveVehicle(null, form.projectId(), form.plateNo(), form.vehicleType(), form.vehicleTypeId(), form.enabled(), form.remark()));
    }

    @PutMapping("/vehicle/listed/update")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Long> update(@Valid @RequestBody VehicleForm form) {
        if (form.id() == null) {
            throw cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors.invalid("车辆编号不能为空");
        }
        return success(service.saveVehicle(form.id(), form.projectId(), form.plateNo(), form.vehicleType(), form.vehicleTypeId(), form.enabled(), form.remark()));
    }

    @GetMapping("/vehicle/monthly/areas")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<java.util.List<ParkingConfigurationService.MonthlyArea>> monthlyAreas(@RequestParam long projectId) {
        return success(service.monthlyAreas(projectId));
    }

    @PostMapping("/vehicle/monthly/create")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Long> monthCard(@Valid @RequestBody MonthlyForm form) {
        return success(service.saveMonthly(form, false));
    }

    @PutMapping("/vehicle/monthly/update")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Long> updateMonth(@Valid @RequestBody MonthlyForm form) {
        return success(service.saveMonthly(form, true));
    }

    @DeleteMapping("/vehicle/monthly/delete")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Boolean> deleteMonth(@RequestParam @Positive long projectId, @RequestParam @Positive long id) {
        service.deleteMonthly(projectId, id);
        return success(true);
    }

    @PostMapping("/vehicle/authorization/create")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write')")
    public CommonResult<Long> grantFree(@Valid @RequestBody ValidityForm form) {
        return success(service.grantFree(form.projectId(), form.plateNo(), form.startsAt(), form.endsAt()));
    }

    @PostMapping("/billing/rule/create")
    @PreAuthorize("@ss.hasPermission('parking:billing:write')")
    public CommonResult<Long> rule(@Valid @RequestBody RuleForm form) {
        return success(service.createRule(form.projectId(), form.name().strip(), form.effectiveAt(), form.freeSeconds(),
                form.deductFree(), form.firstHourCents(), form.laterHourCents(), form.maxCents(), form.graceSeconds(), form.billingMode(), form.rates()));
    }

    @PostMapping("/billing/calculate")
    @PreAuthorize("@ss.hasPermission('parking:billing:query')")
    public CommonResult<BillingEngine.Quote> calculate(@Valid @RequestBody Calculation form) {
        return success(service.calculate(form.projectId(), form.ruleVersion(), form.entryAt(), form.cutoffAt(),
                form.paidCents(), form.discountCents(), form.exempt()));
    }

    public record VehicleForm(Long id, @NotNull @Positive Long projectId, @NotNull @Pattern(regexp=PLATE) String plateNo,
                              @NotBlank String vehicleType, @Positive Long vehicleTypeId, @NotNull Boolean enabled, @Size(max=240) String remark) {}

    public record ValidityForm(@NotNull @Positive Long projectId, @NotNull @Pattern(regexp=PLATE) String plateNo,
                               @NotNull Instant startsAt, @NotNull Instant endsAt) {}

    public record RuleForm(@NotNull @Positive Long projectId, @NotBlank @Size(max=100) String name,
                           @NotNull Instant effectiveAt, @NotNull @Min(0) @Max(86400) Long freeSeconds,
                           @NotNull Boolean deductFree, @NotNull @Min(0) @Max(100000000) Long firstHourCents,
                           @NotNull @Min(0) @Max(100000000) Long laterHourCents,
                           @NotNull @Min(0) @Max(1000000000) Long maxCents,
                           @NotNull @Min(0) @Max(86400) Long graceSeconds,
                           @Pattern(regexp="DAY24|PERIODS") String billingMode,
                           @Valid java.util.List<FeeRule.Rate> rates) {
        @AssertTrue(message="请设置 2 至 24 个时段，起始时间按升序排列且不能重复")
        public boolean isScheduleValid() {
            return !"PERIODS".equals(billingMode) || FeeRule.validRates(rates);
        }
    }

    public record Calculation(@NotNull @Positive Long projectId, @Positive Long ruleVersion,
                              @NotNull Instant entryAt, @NotNull Instant cutoffAt,
                              @NotNull @Min(0) Long paidCents, @NotNull @Min(0) Long discountCents,
                              @NotNull Boolean exempt) {}
}
