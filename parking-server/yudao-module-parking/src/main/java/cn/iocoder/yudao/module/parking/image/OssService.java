package cn.iocoder.yudao.module.parking.image;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets;
import com.aliyun.oss.ClientBuilderConfiguration;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.common.auth.DefaultCredentialProvider;
import com.aliyun.oss.common.comm.SignVersion;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OssService {
    private final ProjectAccess access;
    private final JdbcClient db;
    private final CameraSecrets cipher;
    private static final int MAX = 8 * 1024 * 1024;

    public record Form(Long id, String name, String bucket, String region, String prefix, Boolean enabled,
                       @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String accessKeyId,
                       @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String accessKeySecret) {
        @Override public String toString() { return "OSS[redacted]"; }
    }
    public record View(long id, String name, String bucket, String region, String prefix, boolean enabled, int lanes) {}
    public record Option(long id, String name, boolean enabled) {}

    public List<View> list() {
        return db.sql("""
            SELECT s.id,s.name,s.bucket,s.region,s.prefix,s.enabled,
              (SELECT COUNT(*) FROM park_lane l WHERE l.tenant_id=s.tenant_id AND l.oss_service_id=s.id AND l.deleted=0) AS lanes
            FROM park_oss_service s WHERE s.tenant_id=? ORDER BY s.id DESC
            """).param(access.current().tenantId()).query(View.class).list();
    }

    public List<Option> options() {
        return db.sql("SELECT id,name,enabled FROM park_oss_service WHERE tenant_id=? ORDER BY name")
                .param(access.current().tenantId()).query(Option.class).list();
    }

    private static String clean(String s) { return s == null ? "" : s.strip(); }
    static String prefix(String value) {
        String s = clean(value).replaceFirst("^/+", "");
        if (s.isEmpty()) return "";
        if (!s.endsWith("/")) s += "/";
        if (s.length() > 255) throw CatalogErrors.invalid("目录过长");
        objectKey("", s + "test.jpg");
        return s;
    }

    static String objectKey(String prefix, String path) {
        if (clean(path).isEmpty()) throw CatalogErrors.invalid("暂无 OSS 图片");
        String key = prefix + clean(path).replaceFirst("^/+", "");
        if (key.isEmpty() || key.endsWith("/") || key.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1024
                || key.chars().anyMatch(c -> Character.isISOControl(c) || "\\:?#%".indexOf(c) >= 0)) {
            throw CatalogErrors.invalid("OSS 图片路径无效");
        }
        for (String part : key.split("/")) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) throw CatalogErrors.invalid("OSS 目录无效");
        }
        return key;
    }

    private static final java.util.regex.Pattern ENDPOINT = java.util.regex.Pattern.compile(
            "^(?:https?://)?(?:([a-z0-9][a-z0-9-]{1,61}[a-z0-9])\\.)?oss-([a-z0-9-]+)\\.aliyuncs\\.com/?$");

    static String regionId(String value, String bucket) {
        String region = clean(value).toLowerCase(java.util.Locale.ROOT);
        var match = ENDPOINT.matcher(region);
        if (match.matches()) {
            if (match.group(1) != null && !match.group(1).equals(bucket))
                throw CatalogErrors.invalid("OSS 地址中的 Bucket 与填写的 Bucket 名称不一致");
            region = match.group(2);
        } else if (region.startsWith("oss-")) {
            region = region.substring(4);
        }
        if (region.endsWith("-internal")) region = region.substring(0, region.length() - 9);
        if (region.length() > 48 || !region.matches("[a-z]{2,4}-[a-z0-9]+(?:-[a-z0-9]+)*"))
            throw CatalogErrors.invalid("地域 ID 格式错误，请填写 cn-shenzhen 这样的地域 ID 或阿里云 OSS 地域地址");
        return region;
    }

    @Transactional
    public void save(Form input) {
        long tenant = access.current().tenantId();
        String name = clean(input.name()), bucket = clean(input.bucket()); 
        if (name.isEmpty() || name.length() > 80) throw CatalogErrors.invalid("服务名称需为 1 到 80 个字符");
        if (input.enabled() == null) throw CatalogErrors.invalid("请选择服务启用状态");
        if (!bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]"))
            throw CatalogErrors.invalid("Bucket 名称需为 3 到 63 位小写字母、数字或短横线，首尾不能为短横线，请勿填写域名");
        String region = regionId(input.region(), bucket);
        String dir = prefix(input.prefix());
        String id = clean(input.accessKeyId()), secret = clean(input.accessKeySecret());
        byte[] credentials;
        if (input.id() != null && id.isEmpty() && secret.isEmpty()) {
            credentials = db.sql("SELECT credentials FROM park_oss_service WHERE tenant_id=? AND id=? AND bucket=? FOR UPDATE")
                    .params(tenant, input.id(), bucket).query((rs,i) -> rs.getBytes(1)).optional()
                    .orElseThrow(() -> CatalogErrors.invalid("更换 Bucket 时请重新填写密钥"));
        } else {
            if (!id.matches("[A-Za-z0-9]{8,128}") || !secret.matches("[!-~]{8,256}")) {
                throw CatalogErrors.invalid("请同时填写有效的 AccessKey ID 和 AccessKey Secret");
            }
            credentials = cipher.sealOss(tenant, bucket, id + "\n" + secret);
        }
        try {
            if (input.id() == null) {
                db.sql("INSERT INTO park_oss_service(name,bucket,region,prefix,enabled,credentials,tenant_id) VALUES(?,?,?,?,?,?,?)")
                        .params(name,bucket,region,dir,input.enabled(),credentials,tenant).update();
            } else if (db.sql("""
                    UPDATE park_oss_service SET name=?,bucket=?,region=?,prefix=?,enabled=?,credentials=?
                    WHERE tenant_id=? AND id=?
                    """).params(name,bucket,region,dir,input.enabled(),credentials,tenant,input.id()).update() != 1) {
                throw CatalogErrors.notFound();
            }
        } catch (DuplicateKeyException e) { throw CatalogErrors.invalid("该 OSS 服务名称已存在"); }
    }

    @Transactional
    public void delete(long id) {
        long tenant = access.current().tenantId();
        db.sql("UPDATE park_lane SET oss_service_id=NULL WHERE tenant_id=? AND deleted=1 AND oss_service_id=?")
                .params(tenant,id).update();
        try {
            if (db.sql("DELETE FROM park_oss_service WHERE tenant_id=? AND id=?").params(tenant,id).update() != 1)
                throw CatalogErrors.notFound();
        } catch (DataIntegrityViolationException e) { throw CatalogErrors.invalid("请先解除车道绑定"); }
    }

    private record Source(String region,String bucket,String prefix,byte[] credentials,String path) {}

    public ParkingImageService.ImageDownload gatePicture(long project, String command) {
        var scope = access.current();
        scope.require(project);
        var source = db.sql("""
                SELECT s.region,s.bucket,s.prefix,s.credentials,c.capture_path AS path
                FROM park_device_command c
                JOIN park_lane l ON l.tenant_id=c.tenant_id AND l.project_id=c.project_id AND l.id=c.lane_id AND l.deleted=0
                JOIN park_oss_service s ON s.tenant_id=l.tenant_id AND s.id=l.oss_service_id AND s.enabled=1
                WHERE c.tenant_id=? AND c.project_id=? AND c.command_id=? AND c.capture_path IS NOT NULL
                """).params(scope.tenantId(),project,command).query(Source.class).optional()
                .orElseThrow(() -> CatalogErrors.invalid("未找到抓拍或未配置 OSS"));
        return download(scope.tenantId(),source);
    }

    public ParkingImageService.ImageDownload picture(long project, long passage, boolean plate) {
        var scope = access.current();
        scope.require(project);
        var source = db.sql("""
                SELECT s.region,s.bucket,s.prefix,s.credentials,
                    CASE WHEN ? THEN p.oss_plate_path ELSE p.oss_full_path END AS path
                FROM park_pass_record p
                JOIN park_project pr ON pr.id=p.project_id AND pr.tenant_id=p.tenant_id AND pr.deleted=0
                JOIN park_lane l ON l.tenant_id=p.tenant_id AND l.project_id=p.project_id AND l.id=p.lane_id AND l.deleted=0
                JOIN park_oss_service s ON s.tenant_id=l.tenant_id AND s.id=l.oss_service_id AND s.enabled=1
                WHERE p.tenant_id=? AND p.project_id=? AND p.id=?
                """).params(plate,scope.tenantId(),project,passage).query(Source.class).optional()
                .orElseThrow(() -> CatalogErrors.invalid("车道未绑定可用的 OSS 服务"));
        return download(scope.tenantId(),source);
    }

    private ParkingImageService.ImageDownload download(long tenant,Source source) {
        String key = objectKey(source.prefix(),source.path());
        byte[] bytes = read(tenant,source,key);
        var format = ParkingImageService.verifyImage(bytes);
        return new ParkingImageService.ImageDownload(new ByteArrayResource(bytes),format.type(),bytes.length);
    }

    @org.springframework.transaction.event.TransactionalEventListener
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void storeFrame(ParkingImageService.PassageFrame frame) {
        var source = db.sql("""
                SELECT s.region,s.bucket,s.prefix,s.credentials,'' AS path
                FROM park_pass_record p
                JOIN park_lane l ON l.tenant_id=p.tenant_id AND l.project_id=p.project_id AND l.id=p.lane_id AND l.deleted=0
                JOIN park_oss_service s ON s.tenant_id=l.tenant_id AND s.id=l.oss_service_id AND s.enabled=1
                WHERE p.tenant_id=? AND p.project_id=? AND p.id=? AND p.image_id=? AND p.oss_full_path IS NULL
                """).params(frame.tenant(),frame.project(),frame.passage(),frame.image()).query(Source.class).optional();
        if (source.isEmpty()) return;
        String path = "workbench/" + java.util.UUID.randomUUID() + ".jpg";
        try {
            var client = client(frame.tenant(),source.get());
            try {
                client.putObject(source.get().bucket(),objectKey(source.get().prefix(),path),
                        new java.io.ByteArrayInputStream(frame.bytes()));
            } finally { client.shutdown(); }
            db.sql("""
                    UPDATE park_pass_record SET oss_full_path=? WHERE tenant_id=? AND project_id=? AND id=?
                      AND image_id=? AND oss_full_path IS NULL
                    """).params(path,frame.tenant(),frame.project(),frame.passage(),frame.image()).update();
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("OSS upload failed for passage {}, local copy retained",frame.passage());
        }
    }

    private com.aliyun.oss.OSS client(long tenant, Source source) {
        String[] pair = cipher.openOss(tenant, source.bucket(), source.credentials()).split("\n",2);
        var config = new ClientBuilderConfiguration();
        config.setSignatureVersion(SignVersion.V4);
        config.setConnectionTimeout(3000);
        config.setSocketTimeout(5000);
        config.setMaxErrorRetry(0);
        config.setRedirectEnable(false);
        return OSSClientBuilder.create().endpoint("https://oss-" + source.region() + ".aliyuncs.com")
                .credentialsProvider(new DefaultCredentialProvider(pair[0], pair[1]))
                .region(source.region()).clientConfiguration(config).build();
    }

    private byte[] read(long tenant, Source source, String key) {
        var client = client(tenant,source);
        try (var object = client.getObject(source.bucket(), key)) {
            byte[] data = object.getObjectContent().readNBytes(MAX + 1);
            if (data.length > MAX) throw CatalogErrors.invalid("OSS 图片超过 8 MB");
            return data;
        } catch (OSSException ex) {
            throw CatalogErrors.invalid("NoSuchKey".equals(ex.getErrorCode()) ? "OSS 未找到图片，请核对目录和相机上传状态"
                    : "OSS 读取失败，请核对地域、Bucket 和读取权限");
        } catch (IOException | com.aliyun.oss.ClientException ex) {
            throw CatalogErrors.invalid("OSS 连接失败，请核对地域和网络");
        } finally { client.shutdown(); }
    }
}
