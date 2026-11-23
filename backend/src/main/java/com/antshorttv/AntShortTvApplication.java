package com.antshorttv;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@MapperScan(basePackages = "com.antshorttv", annotationClass = org.apache.ibatis.annotations.Mapper.class)
@EnableScheduling
@SpringBootApplication
// SMS properties are enabled only by RegistrationSmsConfiguration for public registration.
public class AntShortTvApplication {

    public static void main(String[] args) {
        SpringApplication.run(AntShortTvApplication.class, args);
    }
}
