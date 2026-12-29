package cn.iocoder.yudao.module.parking.device.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.device.service.DeviceOperations;
import cn.iocoder.yudao.module.parking.device.service.CameraLedService;
import cn.iocoder.yudao.module.parking.device.service.S100LevelService;
import cn.iocoder.yudao.module.parking.device.service.HuaxiaControlService;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.model.CommandType;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/device")
@RequiredArgsConstructor
@Tag(name = "停车设备通信")
public class DeviceOperationsController {
    private final DeviceOperations operations;
    private final HuaxiaControlService huaxia;

    private final CameraLedService led;
    private final S100LevelService levels;

    @GetMapping("/hx/led/levels")
    @PreAuthorize("@ss.hasPermission('parking:device:query')")
    public CommonResult<S100LevelService.Levels> levels(@RequestParam @Positive long deviceId,
            @RequestParam int channelNo, @RequestParam int addressNo) {
        return success(levels.last(deviceId,channelNo,addressNo));
    }

    @PostMapping("/hx/led/levels")
    @PreAuthorize("@ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:device:update')")
    public CommonResult<String> applyLevels(@RequestParam @Positive long deviceId,
            @RequestParam int channelNo, @RequestParam int addressNo,
            @Valid @RequestBody S100LevelService.Levels values) {
        return success(levels.apply(deviceId,channelNo,addressNo,values));
    }

    @GetMapping("/hx/led")
    @PreAuthorize("@ss.hasPermission('parking:device:query')")
    public CommonResult<CameraLedService.Settings> led(@RequestParam @Positive long deviceId) {
        return success(led.get(deviceId));
    }

    @PostMapping("/hx/led")
    @PreAuthorize("@ss.hasPermission('parking:device:update')")
    public CommonResult<Boolean> saveLed(@RequestParam @Positive long deviceId,
                                         @Valid @RequestBody CameraLedService.Settings settings) {
        led.save(deviceId,settings);
        return success(true);
    }

    @PostMapping("/hx/led/test")
    @PreAuthorize("@ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:device:update')")
    public CommonResult<String> testLed(@RequestParam @Positive long deviceId) {
        return success(led.test(deviceId));
    }

    @GetMapping("/hx/led/qr")
    @PreAuthorize("@ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:device:update')")
    public CommonResult<CameraLedService.QrPage> previewQr(@RequestParam @Positive long deviceId) {
        return success(led.preview(deviceId));
    }

    @PostMapping("/hx/led/qr")
    @PreAuthorize("@ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:device:update')")
    public CommonResult<String> downloadQr(@RequestParam @Positive long deviceId,
                                            @RequestBody CameraLedService.QrPage expected) {
        return success(led.downloadQr(deviceId, expected));
    }

    @GetMapping("/hx/state")
    @PreAuthorize("@ss.hasPermission('parking:device:query')")
    public CommonResult<HuaxiaControlService.State> state(@RequestParam @Positive long deviceId) {
        return success(huaxia.state(deviceId));
    }

    public record MonthlyListRequest(@Positive long projectId, @Positive long deviceId, @NotBlank String serial,
                                     @NotNull HuaxiaAction action, @NotNull @Size(max=100) List<HuaxiaControlService.Card> cards,
                                     boolean confirmAll, int batch, int total) {}

    @PostMapping("/hx/monthly-list")
    @PreAuthorize("@ss.hasPermission('parking:vehicle:write') && @ss.hasPermission('parking:device:query') && @ss.hasPermission('parking:device:update')")
    public CommonResult<String> monthlyList(@Valid @RequestBody MonthlyListRequest request) {
        return success(huaxia.monthlyList(request.projectId(),request.deviceId(),request.serial(),
                request.action(),request.cards(),request.confirmAll(),request.batch(),request.total()));
    }

    public record HxRequest(@Positive long deviceId, @NotNull HuaxiaAction action,
                            boolean confirmed, @NotBlank @Size(max=120) String reason) {}

    @PostMapping("/hx/send")
    @PreAuthorize("@ss.hasPermission('parking:device:query') && (#request.action().query() || "
            + "(#request.action().gate() ? @ss.hasPermission('parking:gate:open') : @ss.hasPermission('parking:device:update')))")
    public CommonResult<String> sendHx(@Valid @RequestBody HxRequest request) {
        return success(huaxia.send(request.deviceId(),request.action(),request.confirmed(),request.reason().strip()));
    }

    public record LaneControl(@Positive long projectId, @Positive long laneId, @Positive long deviceId,
                              @NotNull HuaxiaAction action, boolean confirmed,
                              @NotBlank @Size(max=120) String reason) {}

    @PostMapping("/hx/lane-control")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query') && @ss.hasPermission('parking:device:query')"
            + " && (#request.action().gate() ? @ss.hasPermission('parking:gate:open') : @ss.hasPermission('parking:device:update'))")
    public CommonResult<String> laneControl(@Valid @RequestBody LaneControl request) {
        return success(huaxia.controlLane(request.projectId(), request.laneId(), request.deviceId(),
                request.action(), request.confirmed(), request.reason().strip()));
    }

    @GetMapping("/capabilities")
    @PreAuthorize("@ss.hasPermission('parking:device:query')")
    public CommonResult<Set<DeviceCapability>> capabilities(@RequestParam long deviceId) {
        return success(operations.capabilities(deviceId));
    }

    @GetMapping("/message/page")
    @PreAuthorize("@ss.hasPermission('parking:device:debug')")
    public CommonResult<PageResult<Map<String, Object>>> messages(@RequestParam long deviceId, @Valid PageParam page,
            @RequestParam(required = false) @Size(max = 40) String type,
            @RequestParam(required = false) @Size(max = 24) String plate) {
        return success(operations.messages(deviceId, page, type, plate));
    }

    @GetMapping("/online-log/page")
    @PreAuthorize("@ss.hasPermission('parking:device:debug')")
    public CommonResult<PageResult<Map<String, Object>>> presence(@RequestParam long deviceId, @Valid PageParam page) {
        return success(operations.presence(deviceId, page));
    }

    @GetMapping("/command/recent")
    @PreAuthorize("@ss.hasPermission('parking:device:debug')")
    public CommonResult<List<Map<String, Object>>> commands(@RequestParam long deviceId) {
        return success(operations.commandHistory(deviceId));
    }

    @GetMapping("/alarm/recent")
    @PreAuthorize("@ss.hasPermission('parking:device:debug')")
    public CommonResult<List<Map<String, Object>>> alarms(@RequestParam long deviceId) {
        return success(operations.alarms(deviceId));
    }

    @PostMapping("/command/send")
    @PreAuthorize("(#request.type().name() == 'OPEN_GATE' || #request.type().name() == 'CLOSE_GATE') "
            + "? @ss.hasPermission('parking:gate:open') : @ss.hasPermission('parking:device:debug-send')")
    public CommonResult<String> send(@Valid @RequestBody SendRequest request) {
        if (request.type() == null) {
            throw CatalogErrors.invalid("请选择指令类型");
        }
        return success(operations.send(request.deviceId(), request.type(), request.reason().strip(), request.text()));
    }

    public record SendRequest(@NotNull @Positive Long deviceId, @NotNull CommandType type,
                              @NotBlank @Size(max = 120) String reason, @Size(max = 120) String text) {}
}
