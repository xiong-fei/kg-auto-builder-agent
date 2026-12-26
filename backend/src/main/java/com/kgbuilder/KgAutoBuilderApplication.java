package com.kgbuilder;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan("com.kgbuilder.config")
public class KgAutoBuilderApplication {

    public static void main(String[] args) {
        SpringApplication.run(KgAutoBuilderApplication.class, args);
    }
}
