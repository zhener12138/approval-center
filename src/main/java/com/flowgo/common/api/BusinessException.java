package com.flowgo.common.api;

/** 业务异常：可预期的规则拒绝，由 GlobalExceptionHandler 统一转成 Result。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.name());
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
