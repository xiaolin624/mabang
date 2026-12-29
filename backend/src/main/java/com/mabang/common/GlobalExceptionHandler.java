package com.mabang.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一错误契约：未知资源 404、非法参数/字段 422、权限 403、业务状态 409、内部错误 500。
 * 不向客户端暴露堆栈或底层异常文本。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException exception, HttpServletRequest request) {
        return ResponseEntity.status(exception.getStatus())
                .body(ApiError.of(exception, request.getRequestURI()));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception exception, HttpServletRequest request) {
        ApiException apiException = ApiException.notFound("未找到请求的资源：" + request.getRequestURI() + "。");
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotAllowed(HttpRequestMethodNotSupportedException exception,
                                                           HttpServletRequest request) {
        ApiException apiException = new ApiException(HttpStatus.METHOD_NOT_ALLOWED, ErrorCategory.METHOD_NOT_ALLOWED,
                "METHOD_NOT_ALLOWED", "请求方法 " + exception.getMethod() + " 不受该资源支持。", null);
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleMediaType(HttpMediaTypeNotSupportedException exception,
                                                    HttpServletRequest request) {
        ApiException apiException = new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCategory.INPUT,
                "UNSUPPORTED_MEDIA_TYPE", "请求的 Content-Type 不受支持。", null);
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException exception,
                                                       HttpServletRequest request) {
        ApiException apiException = ApiException.invalidParameter(
                "参数 " + exception.getName() + " 的值不合法，请检查类型和格式。");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParameter(MissingServletRequestParameterException exception,
                                                           HttpServletRequest request) {
        ApiException apiException = ApiException.invalidParameter("缺少必填参数：" + exception.getParameterName() + "。");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleUploadTooLarge(MaxUploadSizeExceededException exception,
                                                         HttpServletRequest request) {
        ApiException apiException = ApiException.input("IMAGE_TOO_LARGE",
                "上传图片超过大小上限 10 MB，请压缩图片后重试；未读取图片，也未返回任何候选。");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiError> handleMissingPart(MissingServletRequestPartException exception,
                                                      HttpServletRequest request) {
        ApiException apiException = ApiException.input("IMAGE_REQUIRED",
                "请上传一张图片（multipart/form-data 字段名 image）。");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiError> handleMultipart(MultipartException exception, HttpServletRequest request) {
        ApiException apiException = ApiException.input("INVALID_UPLOAD",
                "请求必须使用 multipart/form-data 上传图片，字段名为 image。");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(HttpMessageNotReadableException exception,
                                                         HttpServletRequest request) {
        ApiException apiException = ApiException.input("INVALID_REQUEST_BODY",
                "请求体不是合法的 JSON 或字段类型不正确。", null);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("未处理的服务端异常，path={}", request.getRequestURI(), exception);
        ApiException apiException = new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCategory.INTERNAL,
                "INTERNAL_ERROR", "服务暂时无法处理该请求，请稍后重试。", null);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.of(apiException, request.getRequestURI()));
    }
}
