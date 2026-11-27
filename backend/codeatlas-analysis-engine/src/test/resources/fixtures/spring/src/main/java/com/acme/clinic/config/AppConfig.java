package com.acme.clinic.config;

import com.acme.clinic.service.OwnerService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    Object ownerFacade(OwnerService service, Clock clock) {
        return service;
    }
}
