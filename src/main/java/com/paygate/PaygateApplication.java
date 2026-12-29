package com.paygate;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class PaygateApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaygateApplication.class, args);
    }
}
