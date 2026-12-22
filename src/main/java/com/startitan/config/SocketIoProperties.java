package com.startitan.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "startitan.socket")
public record SocketIoProperties(String host, int port) {
}

