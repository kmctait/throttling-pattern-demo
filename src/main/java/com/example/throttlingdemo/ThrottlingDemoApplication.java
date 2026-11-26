package com.example.throttlingdemo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ThrottlingDemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(ThrottlingDemoApplication.class, args);
    }
}
