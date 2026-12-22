package com.rootbridge.zhixiang.userpermissions;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
@MapperScan("com.rootbridge.zhixiang.userpermissions.mapper")
@SpringBootApplication
public class UserPermissionsApplication {
    public static void main(String[] args) {
        SpringApplication.run(UserPermissionsApplication.class, args);
    }

}
