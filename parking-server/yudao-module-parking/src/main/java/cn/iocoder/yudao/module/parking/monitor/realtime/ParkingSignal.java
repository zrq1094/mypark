package cn.iocoder.yudao.module.parking.monitor.realtime;

public record ParkingSignal(String type, long tenantId, long projectId, Long laneId, boolean debug) {}
