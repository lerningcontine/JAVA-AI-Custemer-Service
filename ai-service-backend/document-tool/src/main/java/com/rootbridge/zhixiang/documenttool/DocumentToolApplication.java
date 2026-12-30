package com.rootbridge.zhixiang.documenttool;

import com.rootbridge.zhixiang.documenttool.config.DocumentToolProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(DocumentToolProperties.class)
public class DocumentToolApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocumentToolApplication.class, args);
    }
}
