package cn.iocoder.yudao.module.parking.monitor.controller.admin;

import cn.iocoder.yudao.module.parking.vehicle.MonthlyFilter;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.monitor.ParkingReadService;
import cn.iocoder.yudao.module.parking.monitor.PassageFilter;
import cn.iocoder.yudao.module.parking.monitor.InParkFilter;
import cn.iocoder.yudao.module.parking.monitor.PassageExportService;
import org.springframework.http.ResponseEntity;
import cn.iocoder.yudao.module.parking.payment.ParkingPaymentService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking")
@RequiredArgsConstructor
@Tag(name = "停车记录与收费")
public class ParkingRecordsController {
    private final ParkingReadService records;
    private final PassageExportService passageExport;
    private final SecurityFrameworkService permissions;
    private final ParkingPaymentService payments;

    @GetMapping("/payment/page")
    @PreAuthorize("@ss.hasPermission('parking:payment:query')")
    public CommonResult<PageResult<Map<String,Object>>> paymentPage(@RequestParam @Positive long projectId,
            @Valid PageParam page,
            @RequestParam(required=false) @Pattern(regexp="CASH|WECHAT|ALIPAY|RCB|MOCK") String paymentMethod,
            @RequestParam(required=false) @Pattern(regexp="TEMPORARY|MONTHLY_RENEWAL") String chargeType,
            @RequestParam(required=false) @Size(max=24) String plate,
            @RequestParam(required=false) @Positive Long fromMs,
            @RequestParam(required=false) @Positive Long toMs) {
        return success(records.payments(projectId,page,paymentMethod,chargeType,plate,fromMs,toMs));
    }

    @GetMapping("/{kind:session|order|exception}/page")
    @PreAuthorize("@ss.hasPermission('parking:' + #kind + ':query')")
    public CommonResult<PageResult<Map<String, Object>>> page(@PathVariable String kind, @RequestParam @Positive long projectId,
            @Valid PageParam page, @RequestParam(required = false) @Size(max = 24) String plate) {
        return success(records.page(kind, projectId, page, plate));
    }

    @GetMapping("/session/in-park/plates")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query') && @ss.hasPermission('parking:gate:open')"
            + " && @ss.hasPermission('parking:device:query')")
    public CommonResult<java.util.List<String>> inParkPlates(@RequestParam @Positive long projectId,
            @RequestParam @Size(min=2,max=24) String keyword) {
        return success(records.inParkPlates(projectId, keyword));
    }

    @GetMapping("/session/in-park")
    @PreAuthorize("@ss.hasPermission('parking:session:query')")
    public CommonResult<PageResult<Map<String, Object>>> inPark(@RequestParam @Positive long projectId,
            @Valid PageParam page, @Valid @ModelAttribute InParkFilter filter) {
        return success(records.inPark(projectId, page, filter, permissions.hasPermission("parking:passage:query")));
    }

    @GetMapping("/session/in-park/export")
    @PreAuthorize("@ss.hasPermission('parking:session:query') and @ss.hasPermission('parking:session:export')")
    public ResponseEntity<byte[]> exportInPark(@RequestParam @Positive long projectId, @Valid @ModelAttribute InParkFilter filter) {
        return ResponseEntity.ok()
                .header("Cache-Control","no-store")
                .header("Content-Disposition","attachment; filename=in-park.xlsx")
                .header("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(passageExport.exportInPark(projectId,filter,permissions.hasPermission("parking:passage:query")));
    }

    @GetMapping("/recognition/page")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String, Object>>> recognition(@RequestParam @Positive long projectId,
            @Valid PageParam page, @RequestParam(required = false) @Size(max=24) String plate,
            @RequestParam(required = false) @Size(max=128) String camera,
            @RequestParam(required = false) @Pattern(regexp="ENTRY|EXIT") String direction,
            @RequestParam(required = false) @Positive Long fromMs, @RequestParam(required = false) @Positive Long toMs) {
        return success(records.recognition(projectId, page, plate, camera, direction, fromMs, toMs));
    }

    @GetMapping("/passage/page")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String, Object>>> passages(@RequestParam @Positive long projectId,
            @Valid PageParam page, @Valid @ModelAttribute PassageFilter filter) {
        return success(records.passages(projectId, page, filter, false, permissions.hasPermission("parking:order:query")));
    }

    @GetMapping("/passage/visits")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String,Object>>> visits(@RequestParam @Positive long projectId,
            @RequestParam(defaultValue = "false") boolean realtimeOnly, @Valid PageParam page,
            @Valid @ModelAttribute PassageFilter filter) {
        return success(records.visits(projectId,page,filter,realtimeOnly,permissions.hasPermission("parking:order:query")));
    }

    @GetMapping("/passage/export")
    @PreAuthorize("@ss.hasPermission('parking:passage:query') and @ss.hasPermission('parking:passage:export')")
    public ResponseEntity<byte[]> exportPassages(@RequestParam @Positive long projectId,
            @RequestParam(defaultValue = "false") boolean realtimeOnly, @Valid @ModelAttribute PassageFilter filter) {
        return ResponseEntity.ok()
                .header("Cache-Control","no-store")
                .header("Content-Disposition","attachment; filename=passages.xlsx")
                .header("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(passageExport.export(projectId,filter,realtimeOnly,permissions.hasPermission("parking:order:query")));
    }

    @GetMapping("/manual-gate/page")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String,Object>>> manualGates(@RequestParam @Positive long projectId,
            @Valid PageParam page, @RequestParam(required=false) @Size(max=128) String camera,
            @RequestParam(required=false) @Pattern(regexp="ENTRY|EXIT") String direction,
            @RequestParam(required=false) @Positive Long fromMs, @RequestParam(required=false) @Positive Long toMs,
            @RequestParam(defaultValue="false") boolean successfulOnly) {
        return success(records.manualGates(projectId,page,camera,direction,fromMs,toMs,successfulOnly));
    }

    @GetMapping("/passage/workbench")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String, Object>>> workbenchPassage(@RequestParam @Positive long projectId,
            @Valid PageParam page) {
        return success(records.workbenchPassages(projectId,page,permissions.hasPermission("parking:order:query")));
    }

    @GetMapping("/passage/realtime")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public CommonResult<PageResult<Map<String, Object>>> livePassage(@RequestParam @Positive long projectId,
            @Valid PageParam page, @Valid @ModelAttribute PassageFilter filter) {
        return success(records.passages(projectId, page, filter, true, permissions.hasPermission("parking:order:query")));
    }

    @GetMapping("/vehicle/{kind:monthly|free|blacklist}/page")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:query')")
    public CommonResult<PageResult<Map<String, Object>>> vehicles(@PathVariable String kind, @RequestParam @Positive long projectId,
            @Valid PageParam page, @RequestParam(required = false) @Size(max = 24) String plate,
            @Valid @ModelAttribute MonthlyFilter filter) {
        return success(records.page("vehicle/" + kind, projectId, page, plate,filter));
    }

    @GetMapping("/billing/rule/page")
    @PreAuthorize("@ss.hasPermission('parking:billing:query')")
    public CommonResult<PageResult<Map<String, Object>>> feeRules(@RequestParam @Positive long projectId, @Valid PageParam page) {
        return success(records.page("billing/rule", projectId, page, null));
    }

    @GetMapping("/order/get")
    @PreAuthorize("@ss.hasPermission('parking:order:query')")
    public CommonResult<Map<String, Object>> order(@RequestParam @Positive long projectId, @RequestParam @Positive long id) {
        return success(records.detailOrder(projectId, id));
    }

    @GetMapping("/payment/mock-enabled")
    @PreAuthorize("@ss.hasPermission('parking:payment:mock')")
    public CommonResult<Boolean> mockEnabled() {
        return success(payments.mockEnabled());
    }

    @PostMapping("/payment/mock")
    @PreAuthorize("@ss.hasPermission('parking:payment:mock')")
    public CommonResult<ParkingPaymentService.Receipt> mock(@Valid @RequestBody MockPayRequest request) {
        return success(payments.pay(request.projectId(), request.orderId(), request.amountCents(), request.transactionNo()));
    }

    public record MockPayRequest(@NotNull @Positive Long projectId, @NotNull @Positive Long orderId,
            @NotNull @Positive Long amountCents, @NotNull @Pattern(regexp="[A-Za-z0-9_-]{8,80}") String transactionNo) {}
}
