package cn.iocoder.yudao.module.parkingdevice.driver.qianyi;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import java.util.regex.Pattern;

public final class QianyiTopics {
    // Stored in V042 alongside real product keys. @ cannot occur in a valid key.
    private static final String SHORT = "@short";
    private static final Pattern STANDARD = Pattern.compile("/(?:([A-Za-z0-9_-]{1,64})/)?([A-Za-z0-9_-]{1,64})/user/update");

    private QianyiTopics() {}

    public static String serial(String topic) {
        var match = STANDARD.matcher(topic);
        return match.matches() ? match.group(2) : null;
    }

    static String product(String sn, String topic) {
        if (topic.equals("aiot/plate/" + sn)) return "";
        var match = STANDARD.matcher(topic);
        if (!match.matches() || !sn.equals(match.group(2))) throw new ProtocolException("IDENTITY_MISMATCH");
        return match.group(1)==null ? SHORT : match.group(1);
    }

    static boolean matchesProduct(String route, String declared) {
        if (SHORT.equals(route)) return "".equals(declared);
        return route.isEmpty() || route.equals(declared);
    }

    static String down(String sn, String product) {
        if (product == null || product.isEmpty()) return "device/plate/" + sn;
        if (SHORT.equals(product)) return "/" + sn + "/user/get";
        if (!product.matches("[A-Za-z0-9_-]{1,64}")) throw new ProtocolException("INVALID_TOPIC");
        return "/" + product + "/" + sn + "/user/get";
    }
}
