package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> badRequest(IllegalArgumentException e) {
        return ApiResponse.fail(400, e.getMessage());
    }

    @ExceptionHandler(SecurityException.class)
    public ApiResponse<Void> forbidden(SecurityException e) {
        return ApiResponse.fail(403, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ApiResponse<Void> conflict(IllegalStateException e) {
        return ApiResponse.fail(409, e.getMessage());
    }

    @ExceptionHandler(VllmClient.VllmException.class)
    public ApiResponse<Void> vllm(VllmClient.VllmException e) {
        return ApiResponse.fail(502, "vLLM 模型服务异常：" + e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> other(Exception e) {
        return ApiResponse.fail(500, e.getMessage());
    }
}
