package com.rootbridge.zhixiang.userpermissions.controller;


import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloGateway {

    @GetMapping("/hello")
    public  String helloword(){

        return "你好";
    }

}
