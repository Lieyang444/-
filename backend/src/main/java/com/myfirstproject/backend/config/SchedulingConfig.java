package com.myfirstproject.backend.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 索引消费者轮询开关（guides R7）；参数见 app.index.*，test profile 把间隔推到 1h 由测试手动驱动。 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
