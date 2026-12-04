package com.flowgo.common.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局异常映射。
 *
 * <p>三条原则：
 * <ol>
 *   <li>业务异常 → 200 + 业务码。业务规则拒绝不是"服务器错误"，用 500 表达会让监控告警误报。</li>
 *   <li>认证/授权 → 401/403。这两个必须用 HTTP 状态码，因为浏览器和网关按状态码做行为。</li>
 *   <li>兜底异常 → 500，且响应体里**不出现堆栈和 SQL**。日志里记全量，响应里只给 traceId。</li>
 * </ol>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusiness(BusinessException ex) {
        log.warn("business rejected: code={}, message={}, traceId={}",
                ex.getErrorCode().code(), ex.getMessage(), TraceContext.currentTraceId());
        HttpStatus status = switch (ex.getErrorCode()) {
            case UNAUTHORIZED, TOKEN_EXPIRED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.OK;
        };
        return ResponseEntity.status(status).body(Result.fail(ex.getErrorCode(), ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(this::describe)
                .collect(Collectors.joining("; "));
        return ResponseEntity.ok(Result.fail(ErrorCode.BAD_REQUEST, message));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<Result<Void>> handleDuplicate(DuplicateKeyException ex) {
        // 唯一索引冲突在幂等场景里是"预期内"的结果，不是故障：并发发起同一张单时，
        // 两条请求都会走到 INSERT，数据库把第二条挡下来。这里把它翻译成明确的业务语义。
        log.info("duplicate key rejected (idempotent hit): {}", TraceContext.currentTraceId());
        return ResponseEntity.ok(Result.fail(ErrorCode.CONFLICT, "重复提交，请勿重复操作"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleUnexpected(Exception ex) {
        String traceId = TraceContext.currentTraceId();
        log.error("unexpected error, traceId={}", traceId, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail(ErrorCode.INTERNAL_ERROR, "服务异常，请联系管理员并提供 traceId: " + traceId));
    }

    private String describe(FieldError error) {
        return error.getField() + ": " + error.getDefaultMessage();
    }
}
