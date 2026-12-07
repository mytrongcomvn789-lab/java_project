package com.smartdrone.api.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import com.smartdrone.application.dispatch.DispatchProperties;

// Bật cấu hình ghép đơn (app.dispatch.*) từ application.yml.
@Configuration
@EnableConfigurationProperties(DispatchProperties.class)
public class DispatchConfig { }
