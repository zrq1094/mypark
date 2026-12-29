package cn.iocoder.yudao.module.parking.image.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.image.ParkingImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/image")
@RequiredArgsConstructor
public class ParkingImageController {
    private final ParkingImageService images;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@ss.hasPermission('parking:image:write')")
    public CommonResult<Long> upload(@RequestParam long projectId, @RequestParam(required = false) Long passageId,
            @RequestParam(defaultValue = "false") boolean plateImage, @RequestPart("file") MultipartFile file) throws IOException {
        return success(images.upload(projectId, passageId, plateImage, file));
    }

    @PostMapping(value="/gate-frame", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@ss.hasPermission('parking:gate:open')")
    public CommonResult<Long> gateFrame(@RequestParam long projectId, @RequestParam String commandId,
                                        @RequestPart("file") MultipartFile file) throws IOException {
        return success(images.uploadGateFrame(projectId,commandId,file));
    }

    @GetMapping("/get")
    @PreAuthorize("@ss.hasPermission('parking:passage:query')")
    public ResponseEntity<Resource> get(@RequestParam long projectId, @RequestParam long id) throws IOException {
        var image = images.download(projectId, id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .contentLength(image.byteCount()).header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", "private, no-store").body(image.resource());
    }
}
