package com.tizaia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
@EnableJpaRepositories(considerNestedRepositories = true)
public class TizaIaApplication {
    public static void main(String[] args) {
        SpringApplication.run(TizaIaApplication.class, args);
    }
}
