package cn.iocoder.yudao.module.parking.image.controller.admin;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.image.OssService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/oss")
@RequiredArgsConstructor
public class OssController {
    private final OssService service;

    @GetMapping("/list")
    @PreAuthorize("@ss.hasPermission('parking:oss:manage')")
    public CommonResult<List<OssService.View>> list() { return success(service.list()); }

    @GetMapping("/options")
    @PreAuthorize("@ss.hasAnyPermissions('parking:lane:query','parking:lane:create','parking:lane:update')")
    public CommonResult<List<OssService.Option>> options() { return success(service.options()); }

    @PostMapping("/save")
    @ApiAccessLog(requestEnable = false, sanitizeKeys = {"accessKeyId","accessKeySecret"})
    @PreAuthorize("@ss.hasPermission('parking:oss:manage')")
    public CommonResult<Boolean> save(@RequestBody OssService.Form form) {
        service.save(form);
        return success(true);
    }

    @DeleteMapping("/delete")
    @PreAuthorize("@ss.hasPermission('parking:oss:manage')")
    public CommonResult<Boolean> delete(@RequestParam long id) {
        service.delete(id);
        return success(true);
    }

    @GetMapping("/gate-picture")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public ResponseEntity<Resource> gatePicture(@RequestParam long projectId, @RequestParam String commandId) {
        var image = service.gatePicture(projectId,commandId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .contentLength(image.byteCount()).header("X-Content-Type-Options","nosniff")
                .header("Cache-Control","private, no-store").body(image.resource());
    }

    @GetMapping("/picture")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public ResponseEntity<Resource> picture(@RequestParam long projectId, @RequestParam long passageId,
            @RequestParam(defaultValue="false") boolean plate) {
        var image = service.picture(projectId,passageId,plate);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .contentLength(image.byteCount()).header("X-Content-Type-Options","nosniff")
                .header("Cache-Control","private, no-store").body(image.resource());
    }
}
