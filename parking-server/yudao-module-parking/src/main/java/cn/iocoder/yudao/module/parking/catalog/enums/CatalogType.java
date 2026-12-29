package cn.iocoder.yudao.module.parking.catalog.enums;

public enum CatalogType {
    PROJECT, AREA, LANE, DEVICE;

    public static CatalogType fromPath(String type) {
        return switch (type) {
            case "project" -> PROJECT;
            case "area" -> AREA;
            case "lane" -> LANE;
            case "device" -> DEVICE;
            default -> throw CatalogErrors.invalid("未知的停车资料类型");
        };
    }
}
