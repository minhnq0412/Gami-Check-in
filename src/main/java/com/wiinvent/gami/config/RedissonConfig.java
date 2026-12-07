package com.wiinvent.gami.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(RedisProperties props) {
        Config config = new Config();
        var single = config.useSingleServer()
                .setAddress(props.address())
                .setDatabase(props.database())
                .setConnectionPoolSize(props.connectionPoolSize())
                .setConnectionMinimumIdleSize(props.connectionMinimumIdleSize())
                .setConnectTimeout((int) props.connectTimeout().toMillis())
                .setTimeout((int) props.timeout().toMillis())
                // Redisson re-sends a command that hit a timeout or a dropped connection this many times.
                .setRetryAttempts(props.retryAttempts())
                .setRetryInterval((int) props.retryInterval().toMillis());
        if (StringUtils.hasText(props.password())) {
            single.setPassword(props.password());
        }
        return Redisson.create(config);
    }
}
