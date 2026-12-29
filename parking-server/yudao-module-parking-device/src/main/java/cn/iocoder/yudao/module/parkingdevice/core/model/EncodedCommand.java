package cn.iocoder.yudao.module.parkingdevice.core.model;

public record EncodedCommand(String topic, byte[] payload) {
}
