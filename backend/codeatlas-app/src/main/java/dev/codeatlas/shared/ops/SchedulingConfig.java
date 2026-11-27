package dev.codeatlas.shared.ops;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} and provides the {@code TaskScheduler} used by the analysis worker. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {
}
