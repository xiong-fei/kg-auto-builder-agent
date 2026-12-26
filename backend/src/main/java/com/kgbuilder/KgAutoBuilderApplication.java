package com.kgbuilder;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan("com.kgbuilder.config")
@MapperScan("com.kgbuilder.model.mapper")
public class KgAutoBuilderApplication {

    public static void main(String[] args) {
        SpringApplication.run(KgAutoBuilderApplication.class, args);
    }
}
