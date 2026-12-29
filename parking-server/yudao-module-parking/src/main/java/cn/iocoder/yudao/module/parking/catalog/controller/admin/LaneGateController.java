package cn.iocoder.yudao.module.parking.catalog.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/lane/gate")
@RequiredArgsConstructor
public class LaneGateController {
    private final LaneGateRules rules;
    private final ParkingSessionService sessions;

    @GetMapping("/targets")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<List<LaneGateRules.Target>> targets(@RequestParam long laneId) {
        return success(rules.targets(laneId));
    }

    @PutMapping("/batch")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<Integer> batch(@Valid @RequestBody LaneGateRules.Batch form) {
        return success(rules.apply(form));
    }

    @GetMapping("/popup")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<Integer> popup(@RequestParam long laneId) {
        return success(rules.popupSeconds(laneId));
    }

    @GetMapping("/popup-settings")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<LaneGateRules.Popup> popupSettings(@RequestParam long laneId) {
        return success(rules.popup(laneId));
    }

    @PutMapping("/popup")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<Boolean> popup(@RequestParam long laneId, @RequestParam int seconds, @RequestParam(required=false) Boolean recordEntry) {
        rules.savePopup(laneId, seconds, recordEntry);
        return success(true);
    }

    @GetMapping("/list")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<List<LaneGateRules.Row>> list(@RequestParam long laneId) {
        return success(rules.list(laneId));
    }

    @PutMapping("/save")
    @PreAuthorize("@ss.hasPermission('parking:lane:gate-config')")
    public CommonResult<Boolean> save(@Valid @RequestBody LaneGateRules.Save form) {
        rules.save(form);
        return success(true);
    }

    public record ManualPlate(@Positive long projectId, @Positive long laneId, @Positive long deviceId,
                              @NotBlank @Pattern(regexp="ENTRY|EXIT") String direction,
                              @NotBlank @Size(max=24) String plateNo,
                              @NotBlank @Pattern(regexp="AUTO|TEMPORARY|MONTHLY|FREE") String vehicleType,
                              @Size(max=120) String remark) {}

    @PostMapping("/manual-plate")
    @PreAuthorize("@ss.hasPermission('parking:workbench:query') && @ss.hasPermission('parking:device:query')"
            + " && @ss.hasPermission('parking:gate:open')")
    public CommonResult<String> manualPlate(@Valid @RequestBody ManualPlate form) {
        return success(sessions.manualPlate(form.projectId(), form.laneId(), form.deviceId(), form.direction(),
                form.plateNo(), form.vehicleType(), form.remark()));
    }

    @PostMapping("/approve")
    @PreAuthorize("@ss.hasPermission('parking:gate:open') && @ss.hasPermission('parking:passage:query')")
    public CommonResult<Boolean> approve(@RequestParam long projectId, @RequestParam long passageId) {
        sessions.approve(projectId, passageId);
        return success(true);
    }
}
