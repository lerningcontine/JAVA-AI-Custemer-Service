package com.rootbridge.zhixiang.aiservioce.common;

/** 与前端统一响应结构 { code, data, msg } 保持一致 */
public record ApiResponse<T>(int code, T data, String msg) {
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(200, data, "ok");
    }
    public static <T> ApiResponse<T> fail(int code, String msg) {
        return new ApiResponse<>(code, null, msg);
    }
}
