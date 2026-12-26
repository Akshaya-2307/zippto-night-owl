package com.zippto.analytics;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class ZipptoAnalyticsApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZipptoAnalyticsApplication.class, args);
    }
}
