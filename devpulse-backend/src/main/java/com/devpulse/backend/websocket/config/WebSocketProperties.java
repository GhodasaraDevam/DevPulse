package com.devpulse.backend.websocket.config;

import jakarta.validation.constraints.Min;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for WebSocket/STOMP endpoints, origins, and transport limits.
 */
@Validated
@ConfigurationProperties(prefix = "app.websocket")
public class WebSocketProperties {

    private List<String> allowedOrigins = new ArrayList<>();

    @Min(1000)
    private long heartbeatServerMs = 10000;

    @Min(1000)
    private long heartbeatClientMs = 10000;

    @Min(1024)
    private int messageSizeLimitBytes = 65536;

    @Min(1024)
    private int sendBufferSizeLimitBytes = 524288;

    @Min(1000)
    private int sendTimeLimitMs = 15000;

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    public long getHeartbeatServerMs() {
        return heartbeatServerMs;
    }

    public void setHeartbeatServerMs(long heartbeatServerMs) {
        this.heartbeatServerMs = heartbeatServerMs;
    }

    public long getHeartbeatClientMs() {
        return heartbeatClientMs;
    }

    public void setHeartbeatClientMs(long heartbeatClientMs) {
        this.heartbeatClientMs = heartbeatClientMs;
    }

    public int getMessageSizeLimitBytes() {
        return messageSizeLimitBytes;
    }

    public void setMessageSizeLimitBytes(int messageSizeLimitBytes) {
        this.messageSizeLimitBytes = messageSizeLimitBytes;
    }

    public int getSendBufferSizeLimitBytes() {
        return sendBufferSizeLimitBytes;
    }

    public void setSendBufferSizeLimitBytes(int sendBufferSizeLimitBytes) {
        this.sendBufferSizeLimitBytes = sendBufferSizeLimitBytes;
    }

    public int getSendTimeLimitMs() {
        return sendTimeLimitMs;
    }

    public void setSendTimeLimitMs(int sendTimeLimitMs) {
        this.sendTimeLimitMs = sendTimeLimitMs;
    }
}
