package com.impulsecourt;

import com.impulsecourt.config.SarvamProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(SarvamProperties.class)
public class ImpulseCourtApplication {

    public static void main(String[] args) {
        SpringApplication.run(ImpulseCourtApplication.class, args);
    }
}
