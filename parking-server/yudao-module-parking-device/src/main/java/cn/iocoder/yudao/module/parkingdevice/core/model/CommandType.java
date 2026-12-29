package cn.iocoder.yudao.module.parkingdevice.core.model;

public enum CommandType {
    OPEN_GATE("gate"), CLOSE_GATE("gate"), CAPTURE("capture"), VOICE("voice"), LED_DISPLAY("led"),
    SYNC_WHITELIST("whitelist"), QUERY_STATUS("config"), SET_CONFIG("config"), REBOOT("config");

    private final String topic;

    CommandType(String topic) {
        this.topic = topic;
    }

    public String topic() {
        return topic;
    }
}
