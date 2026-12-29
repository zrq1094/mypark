package cn.iocoder.yudao.module.parkingdevice.core.model;

public record DeviceContext(long id, long tenantId, long projectId, long laneId, String deviceSn, String brand,
                            String model, String protocolVersion, String firmwareVersion, String direction,
                            boolean enabled, boolean online, boolean laneControl, String boardType, String qyProduct,
                            boolean auxiliary) {
    public DeviceContext(long id, long tenantId, long projectId, long laneId, String deviceSn, String brand,
                         String model, String protocolVersion, String firmwareVersion, String direction,
                         boolean enabled, boolean online, boolean laneControl, String boardType, String qyProduct) {
        this(id,tenantId,projectId,laneId,deviceSn,brand,model,protocolVersion,firmwareVersion,direction,
                enabled,online,laneControl,boardType,qyProduct,false);
    }

    public DeviceContext(long id, long tenantId, long projectId, long laneId, String deviceSn, String brand,
                         String model, String protocolVersion, String firmwareVersion, String direction,
                         boolean enabled, boolean online, boolean laneControl, String boardType) {
        this(id,tenantId,projectId,laneId,deviceSn,brand,model,protocolVersion,firmwareVersion,direction,
                enabled,online,laneControl,boardType,null);
    }

    public DeviceContext(long id, long tenantId, long projectId, long laneId, String deviceSn, String brand,
                         String model, String protocolVersion, String firmwareVersion, String direction,
                         boolean enabled, boolean online, boolean laneControl) {
        this(id, tenantId, projectId, laneId, deviceSn, brand, model, protocolVersion, firmwareVersion,
                direction, enabled, online, laneControl, "NONE");
    }

    public boolean hasFangKong() {
        return supportedCamera() && "FK".equals(boardType);
    }

    public boolean hasDisplayBoard() {
        return hasS100() || hasFangKong();
    }

    public boolean hasS100() {
        return supportedCamera() && "S100".equals(boardType);
    }

    public DeviceContext(long id, long tenantId, long projectId, long laneId, String deviceSn, String brand,
                         String model, String protocolVersion, String firmwareVersion, String direction,
                         boolean enabled, boolean online) {
        this(id, tenantId, projectId, laneId, deviceSn, brand, model, protocolVersion, firmwareVersion,
                direction, enabled, online, false);
    }

    public boolean liveGate() {
        return !auxiliary && laneControl && enabled && supportedCamera();
    }

    public boolean supportedCamera() {
        return ("QY".equals(brand) && "4.23".equals(protocolVersion))
                || ("HX".equals(brand) && "1.21".equals(protocolVersion))
                || ("VZ".equals(brand) && "1.0".equals(protocolVersion));
    }

    public boolean simulator() {
        return "SIMULATOR".equals(brand);
    }
}
