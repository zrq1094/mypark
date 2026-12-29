package cn.iocoder.yudao.module.parking.catalog.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import cn.iocoder.yudao.framework.common.exception.ServiceException;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;

public final class CatalogErrors {
    private static final ErrorCode INVALID = new ErrorCode(1_082_000_000, "{}");
    private static final ErrorCode NOT_FOUND = new ErrorCode(1_082_000_001, "停车资料不存在");
    private static final ErrorCode SCOPE = new ErrorCode(403, "没有该项目权限");
    private static final ErrorCode DUPLICATE = new ErrorCode(1_082_000_002, "编号或相机位置已被使用");

    private CatalogErrors() {}

    public static ServiceException invalid(String message) {
        return exception(INVALID, message);
    }

    public static ServiceException notFound() {
        return exception(NOT_FOUND);
    }

    public static ServiceException scope() {
        return exception(SCOPE);
    }

    public static ServiceException duplicate() {
        return exception(DUPLICATE);
    }
}
