package com.tizaia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TizaIaApplication {
    public static void main(String[] args) {
        SpringApplication.run(TizaIaApplication.class, args);
    }
}
