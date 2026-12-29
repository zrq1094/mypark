package cn.iocoder.yudao.module.parking.catalog.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Service
public class ProjectGeocoder {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String key;

    public ProjectGeocoder(@Value("${MR_TENCENT_LBS_KEY:}") String key) {
        this.key = key.trim();
    }

    static void validate(BigDecimal latitude, BigDecimal longitude) {
        if (latitude == null || longitude == null || latitude.scale() > 8 || longitude.scale() > 8
                || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
                || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            throw CatalogErrors.invalid("请输入有效的纬度、经度，最多保留 8 位小数");
        }
    }

    public String address(BigDecimal latitude, BigDecimal longitude) {
        validate(latitude, longitude);
        if (!key.matches("[A-Za-z0-9_-]+")) {
            throw CatalogErrors.invalid("请配置腾讯地图 WebService Key，或手动填写车场地址");
        }
        URI uri = URI.create("https://apis.map.qq.com/ws/geocoder/v1/?location="
                + latitude.toPlainString() + "," + longitude.toPlainString() + "&key=" + key);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                return parse(response.body());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Never expose the provider URL containing the key.
        }
        throw CatalogErrors.invalid("暂时无法连接腾讯地图，请重试或手动填写车场地址");
    }

    static String parse(String body) {
        var json = JsonUtils.parseTreeQuietly(body);
        if (json != null && json.path("status").asInt(-1) == 0) {
            String address = json.path("result").path("address").asText("").trim();
            if (!address.isEmpty()) return address;
        }
        throw CatalogErrors.invalid("腾讯地图未返回地址，请检查坐标及密钥权限，或手动填写车场地址");
    }
}
