package com.myfirstproject.backend.home;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 两档缓存：榜单 TTL 3600s（S3.2），区块 TTL 300s（S2.5/S6.1）。 */
@Configuration
public class HomeConfig {

    @Bean
    BlockCache homeRankCache(@Value("${app.home.rank-ttl-seconds:3600}") long seconds) {
        return new BlockCache(Duration.ofSeconds(seconds));
    }

    @Bean
    BlockCache homeBlockCache(@Value("${app.home.block-ttl-seconds:300}") long seconds) {
        return new BlockCache(Duration.ofSeconds(seconds));
    }
}
