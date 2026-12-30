package com.rootbridge.zhixiang.userpermissions.exception;

import com.rootbridge.zhixiang.userpermissions.entity.ReturnInformation;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ReturnInformation> handleAccessDenied(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ReturnInformation.of(403, null, e.getMessage()));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ReturnInformation> handleDuplicateKey(DuplicateKeyException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ReturnInformation.of(409, null, "用户名、邮箱或手机号已存在"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ReturnInformation> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ReturnInformation.of(400, null, e.getMessage()));
    }

    /** SessionManager 在 Redis 读写失败时抛出，返回 503 让调用方可重试 */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ReturnInformation> handleIllegalState(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ReturnInformation.of(503, null, e.getMessage()));
    }
}
