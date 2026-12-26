package com.guide.common.exception;

import com.guide.common.api.ErrorCode;
import com.guide.common.api.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 全局异常处理：业务异常与非受控异常统一转 Result。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 上传上限取自 multipart 配置，保证「提示的阈值」与「实际拦下的大小」是同一个数 */
    @Value("${spring.servlet.multipart.max-file-size:50MB}")
    private String maxFileSize;

    @ExceptionHandler(BizException.class)
    public Result<Void> handleBiz(BizException e) {
        return Result.fail(e.getCode(), e.getMessage());
    }

    /**
     * 上传超限：multipart 的拒绝发生在 **controller 之前**，不接这一手的话
     * 管理员看到的是一个跟本系统毫无关系的错误页（见 `docs/architecture/链路B-知识库入库.md`「上传的校验边界」）。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> handleMaxUpload(MaxUploadSizeExceededException e) {
        log.warn("上传被 multipart 上限拦下：{}", e.getMessage());
        return Result.fail(ErrorCode.FILE_TOO_LARGE.getCode(), "文件过大，单个文件不超过 " + maxFileSize);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValid(MethodArgumentNotValidException e) {
        // 校验注解已包含字段中文名，Java 属性名（尤其是 @AssertTrue 方法名）不面向用户。
        String msg = e.getBindingResult().getFieldErrors().stream()
                .filter(f -> !f.isBindingFailure())
                .map(FieldError::getDefaultMessage)
                .filter(message -> message != null && !message.isBlank())
                .findFirst()
                .orElse(ErrorCode.PARAM_INVALID.getMessage());
        return Result.fail(ErrorCode.PARAM_INVALID.getCode(), msg);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParameter() {
        return Result.fail(ErrorCode.PARAM_INVALID.getCode(), "缺少必要参数");
    }

    /** 类型转换异常可能包含请求原文。格式问题只返回固定提示，避免写入通用错误日志。 */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public Result<Void> handleInvalidFormat() {
        return Result.fail(ErrorCode.PARAM_INVALID.getCode(), "请检查填写的内容和格式");
    }

    @ExceptionHandler(Exception.class)
    public Result<Void> handleOther(Exception e) {
        log.error("unhandled exception", e);
        return Result.fail(ErrorCode.INTERNAL_ERROR);
    }
}
