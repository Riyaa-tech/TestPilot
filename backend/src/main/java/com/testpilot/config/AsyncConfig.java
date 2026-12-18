package com.testpilot.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** Lets slow side tasks (like posting a GitHub check run) run after the HTTP answer is sent. */
@Configuration
@EnableAsync
public class AsyncConfig {
}
