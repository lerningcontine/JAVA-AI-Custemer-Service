package com.rootbridge.zhixiang.documenttool.api;

import lombok.AllArgsConstructor;
import lombok.Data;

/** 与前端统一响应结构 { code, data, msg } 保持一致 */
@Data
@AllArgsConstructor
public class ApiResponse<T> {

    private int code;
    private T data;
    private String msg;

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(200, data, "ok");
    }

    public static <T> ApiResponse<T> fail(int code, String msg) {
        return new ApiResponse<>(code, null, msg);
    }
}
