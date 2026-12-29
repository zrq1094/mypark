package cn.iocoder.yudao.module.parking.image;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Base64;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.slf4j.LoggerFactory;

@Service
@RequiredArgsConstructor
public class ParkingImageService {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final StorageProvider storage;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public long upload(long project, Long passage, boolean plateImage, MultipartFile multipart) throws IOException {
        Map<String, Object> scope = scope(project);
        if (multipart.isEmpty() || multipart.getSize() > MAX_BYTES) {
            throw CatalogErrors.invalid("请选择 2 MB 以内的 JPEG 或 PNG 图片");
        }
        byte[] body = multipart.getBytes();
        if (body.length == 0 || body.length > MAX_BYTES) {
            throw CatalogErrors.invalid("请选择 2 MB 以内的 JPEG 或 PNG 图片");
        }
        return save(scope, passage, plateImage, body, SecurityFrameworkUtils.getLoginUserId());
    }

    // Trust only the device scope resolved from the authenticated topic.
    public boolean attachCameraImages(DeviceEvent event, long passage) {
        var device = event.device();
        Map<String, Object> scope = Map.of("tenant", device.tenantId(), "project", device.projectId());
        if (event.data().path("externalPictures").asBoolean()) {
            jdbc.sql("""
                    UPDATE park_pass_record SET oss_full_path=NULLIF(?,''),oss_plate_path=NULLIF(?,'')
                    WHERE tenant_id=? AND project_id=? AND id=? AND device_id=?
                    """).params(event.data().path("fullPicPath").asText(""), event.data().path("platePicPath").asText(""),
                            device.tenantId(), device.projectId(), passage, device.id()).update();
        }
        boolean valid = true;
        for (String field : new String[]{"fullPic", "platePic"}) {
            var value = event.data().get(field);
            if (value == null) continue;
            String encoded = value.asText("");
            var length = event.data().get(field + "Len");
            if (encoded.isEmpty() || encoded.length() > 4 * ((MAX_BYTES + 2) / 3)
                    || (length != null && length.asInt(-1) != encoded.length())) {
                valid = false;
                continue;
            }
            try {
                byte[] bytes = Base64.getDecoder().decode(encoded);
                if (bytes.length > MAX_BYTES) {
                    valid = false;
                    continue;
                }
                save(scope, passage, "platePic".equals(field), bytes, 0L);
            } catch (IOException | IllegalArgumentException | ServiceException error) {
                valid = false;
                LoggerFactory.getLogger(getClass()).warn("Camera image rejected: device={}, passage={}, field={}",
                        device.id(), passage, field);
            }
        }
        return valid;
    }

    private record Capture(long id, String eventId) {}
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;
    record PassageFrame(long tenant,long project,long passage, long image, byte[] bytes) {}

    private Long target(long tenant,long project,Capture command) {
        if (command.eventId()==null) return null;
        return jdbc.sql("""
                SELECT p.id FROM park_pass_record p JOIN park_device_command c
                  ON c.tenant_id=p.tenant_id AND c.project_id=p.project_id AND c.lane_id=p.lane_id
                  AND c.device_id=p.device_id AND c.event_id=p.event_id
                WHERE c.id=? AND p.tenant_id=? AND p.project_id=? AND p.historical=0
                  AND p.image_id IS NULL AND p.oss_full_path IS NULL FOR UPDATE
                """).params(command.id(),tenant,project).query(Long.class).optional().orElse(null);
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor=Exception.class)
    public void attachCapture(DeviceEvent event) throws IOException {
        var d = event.device();
        var data = event.data();
        var id = jdbc.sql("""
                SELECT id,event_id FROM park_device_command WHERE tenant_id=? AND project_id=? AND lane_id=? AND device_id=?
                  AND capture_request=? AND command_type='HX_OPEN' AND simulated=0 AND status='EXECUTED'
                  AND capture_image_id IS NULL AND capture_path IS NULL
                  AND replied_at>=? FOR UPDATE
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),data.path("whichMsg").asText(),
                        java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusSeconds(60))
                .query(Capture.class).optional();
        if (id.isEmpty()) return;
        var command = id.get();
        Long passage = target(d.tenantId(),d.projectId(),command);
        if (command.eventId()!=null && passage==null) return;
        String pic = data.path("pic").asText("");
        if (!pic.isEmpty()) {
            if (pic.length()>4*((MAX_BYTES+2)/3) || data.path("picLen").asInt(pic.length())!=pic.length())
                throw CatalogErrors.invalid("抓拍图片长度异常");
            byte[] bytes = Base64.getDecoder().decode(pic);
            if (bytes.length>MAX_BYTES) throw CatalogErrors.invalid("抓拍图片过大");
            long image = save(Map.of("tenant",d.tenantId(),"project",d.projectId()),passage,false,bytes,0L);
            if (passage!=null) events.publishEvent(new PassageFrame(d.tenantId(),d.projectId(),passage,image,bytes));
            jdbc.sql("UPDATE park_device_command SET capture_image_id=? WHERE id=?").params(image,command.id()).update();
        } else {
            String path = data.path("picPath").asText("");
            if (!path.isBlank() && path.length()<=1024) {
                jdbc.sql("UPDATE park_device_command SET capture_path=? WHERE id=?").params(path,command.id()).update();
                if (passage!=null) jdbc.sql("UPDATE park_pass_record SET oss_full_path=? WHERE id=? AND tenant_id=? AND project_id=?")
                        .params(path,passage,d.tenantId(),d.projectId()).update();
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor=Exception.class)
    public long uploadGateFrame(long project, String command, MultipartFile file) throws IOException {
        var scope = scope(project);
        long operator = SecurityFrameworkUtils.getLoginUserId();
        var id = jdbc.sql("""
                SELECT id,event_id FROM park_device_command WHERE tenant_id=:tenant AND project_id=:project
                  AND command_id=:command AND operator_id=:operator AND simulated=0
                  AND (event_id IS NULL OR event_id LIKE 'desk-%' OR event_id LIKE 'manual-%')
                  AND command_type IN ('QY_OPEN','VZ_OPEN') AND status='EXECUTED' AND capture_image_id IS NULL
                  AND replied_at>=DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 30 SECOND) FOR UPDATE
                """).params(scope).param("command",command).param("operator",operator).query(Capture.class)
                .optional().orElseThrow(CatalogErrors::notFound);
        if (file.isEmpty() || file.getSize()>MAX_BYTES) throw CatalogErrors.invalid("抓拍图片过大或为空");
        long tenant = ((Number)scope.get("tenant")).longValue();
        Long passage = target(tenant,project,id);
        if (id.eventId()!=null && passage==null) throw CatalogErrors.notFound();
        byte[] bytes = file.getBytes();
        long image = save(scope,passage,false,bytes,operator);
        if (passage!=null) events.publishEvent(new PassageFrame(tenant,project,passage,image,bytes));
        jdbc.sql("UPDATE park_device_command SET capture_image_id=? WHERE id=?").params(image,id.id()).update();
        return image;
    }

    private long save(Map<String, Object> scope, Long passage, boolean plateImage, byte[] body, long uploader) throws IOException {
        ImageFormat format = verifyImage(body);
        String key = UUID.randomUUID().toString().replace("-", "");
        storage.store(key, body);
        try {
            return transactions.execute(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) {
                            try { storage.remove(key); }
                            catch (IOException e) { LoggerFactory.getLogger(getClass()).warn("Image rollback cleanup failed"); }
                        }
                    }
                });
                var id = new GeneratedKeyHolder();
                jdbc.sql("""
                        INSERT INTO park_image(tenant_id,project_id,storage_key,media_type,byte_count,width_px,height_px,uploader_id)
                        VALUES(:tenant,:project,:key,:type,:size,:width,:height,:user)
                        """).params(scope).param("key", key).param("type", format.type()).param("size", body.length)
                        .param("width", format.width()).param("height", format.height())
                        .param("user", uploader).update(id, "id");
                long imageId = id.getKey().longValue();
                if (passage != null) {
                    String column = plateImage ? "plate_image_id" : "image_id";
                    if (jdbc.sql("UPDATE park_pass_record SET " + column
                            + "=:image WHERE tenant_id=:tenant AND project_id=:project AND id=:passage")
                            .params(scope).param("image", imageId).param("passage", passage).update() != 1) {
                        throw CatalogErrors.notFound();
                    }
                }
                return imageId;
            });
        } catch (RuntimeException failure) {
            try {
                storage.remove(key);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public ImageDownload download(long project, long id) throws IOException {
        ImageRow row = jdbc.sql("""
                SELECT storage_key,media_type,byte_count FROM park_image
                 WHERE tenant_id=:tenant AND project_id=:project AND id=:id
                """).params(scope(project)).param("id", id).query(ImageRow.class).optional().orElseThrow(CatalogErrors::notFound);
        return new ImageDownload(storage.open(row.storageKey()), row.mediaType(), row.byteCount());
    }

    private Map<String, Object> scope(long project) {
        var scope = access.current();
        catalog.scopedProject(project, scope);
        return Map.of("tenant", scope.tenantId(), "project", project);
    }

    static ImageFormat verifyImage(byte[] body) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(body))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw CatalogErrors.invalid("仅支持 JPEG 和 PNG");
            }
            ImageReader reader = readers.next();
            try {
                String type = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> throw CatalogErrors.invalid("仅支持 JPEG 和 PNG");
                };
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > 8192 || height > 8192 || (long) width * height > 20_000_000) {
                    throw CatalogErrors.invalid("车辆图片尺寸超出限制");
                }
                return new ImageFormat(type, width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException failure) {
            throw CatalogErrors.invalid("无法读取图片格式");
        }
    }

    record ImageFormat(String type, int width, int height) {}
    private record ImageRow(String storageKey, String mediaType, long byteCount) {}
    public record ImageDownload(Resource resource, String mediaType, long byteCount) {}
}
