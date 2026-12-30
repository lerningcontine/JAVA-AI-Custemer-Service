package com.rootbridge.zhixiang.humancustomerservice.web;

public record ApiResponse<T>(int code, T data, String msg) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(200, data, "ok");
    }

    public static <T> ApiResponse<T> error(int code, String msg) {
        return new ApiResponse<>(code, null, msg);
    }
}
