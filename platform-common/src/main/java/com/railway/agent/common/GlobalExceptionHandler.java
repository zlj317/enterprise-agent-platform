package com.railway.agent.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/** 将框架和服务层异常统一转换为平台标准响应结构。 */
@RestControllerAdvice
public class GlobalExceptionHandler {
    /** 仅在服务端记录完整异常，避免向 API 调用方暴露堆栈。 */
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 保留 ApiException 中显式携带的 HTTP 状态码。 */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApi(ApiException ex) {
        return ResponseEntity.status(ex.getCode()).body(ApiResponse.fail(ex.getCode(), ex.getMessage()));
    }

    /** 将 Spring Security 拒绝异常统一为不泄露细节的 403 响应。 */
    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<ApiResponse<Void>> handleDenied(Exception ex) {
        return ResponseEntity.status(403).body(ApiResponse.fail(403, "You do not have permission to perform this operation"));
    }

    /** 将 Bean Validation 字段错误合并为一个便于阅读的 400 提示。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage).collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, message));
    }

    /** JSON 无法解析或请求体缺失时返回稳定 400，不暴露 Jackson 内部路径。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, "Request body is missing or contains invalid JSON"));
    }

    /** 路径变量或查询参数类型不匹配时返回统一 400。 */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<ApiResponse<Void>> handleParameter(Exception ex) {
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, "Request parameter is missing or has an invalid type"));
    }

    /** 未注册的静态资源或路由返回标准 404 信封。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingResource(NoResourceFoundException ex) {
        return ResponseEntity.status(404).body(ApiResponse.fail(404, "Resource not found"));
    }

    /** Multipart 上传超过限制时返回稳定错误提示。 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleUpload(MaxUploadSizeExceededException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, "Uploaded file exceeds the configured size limit"));
    }

    /** 记录完整异常并返回通用 500，禁止向客户端泄露内部实现。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled request failure: {} {}", request.getMethod(), request.getRequestURI(), ex);
        return ResponseEntity.status(500).body(ApiResponse.fail(500, "The platform encountered an internal error. Please retry or contact an administrator."));
    }
}
