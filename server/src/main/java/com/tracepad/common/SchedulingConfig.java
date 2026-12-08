package com.tracepad.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled} jobs, such as the daily purge. */
@Configuration
@EnableScheduling
class SchedulingConfig {
}
