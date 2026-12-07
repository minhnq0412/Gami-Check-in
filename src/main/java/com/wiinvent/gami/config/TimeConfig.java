package com.wiinvent.gami.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TimeConfig {

    // Business rules (check-in windows, month reset) are defined in the configured zone, not the JVM default.
    @Bean
    public Clock clock(CheckinProperties props) {
        return Clock.system(props.zone());
    }
}
