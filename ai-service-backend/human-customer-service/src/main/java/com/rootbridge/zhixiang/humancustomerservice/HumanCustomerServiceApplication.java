package com.rootbridge.zhixiang.humancustomerservice;

import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(HumanProperties.class)
public class HumanCustomerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(HumanCustomerServiceApplication.class, args);
    }
}
