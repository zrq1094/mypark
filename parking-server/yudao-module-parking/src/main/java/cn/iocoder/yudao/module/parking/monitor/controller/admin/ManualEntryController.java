package cn.iocoder.yudao.module.parking.monitor.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.EntryOption;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/parking/session/manual-entry")
@RequiredArgsConstructor
@PreAuthorize("@ss.hasPermission('parking:session:query') && @ss.hasPermission('parking:session:create')")
public class ManualEntryController {
    private final ParkingSessionService sessions;

    @GetMapping("/options")
    public CommonResult<List<EntryOption>> options(@RequestParam @Positive long projectId) {
        return CommonResult.success(sessions.entryOptions(projectId));
    }

    public record Entry(@Positive long projectId, @Positive long areaId, @Positive Long laneId,
                        @NotBlank @Size(max=24) String plateNo, @Positive long entryAt,
                        @Size(max=120) String remark) {}

    @PostMapping
    public CommonResult<Long> create(@Valid @RequestBody Entry form) {
        return CommonResult.success(sessions.addEntry(form.projectId(),form.areaId(),form.laneId(),
                form.plateNo(),form.entryAt(),form.remark()));
    }
}
