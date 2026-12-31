package io.testpilot.backend.config;

import io.testpilot.backend.update.UpdateEvents;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final UpdateEvents events;
    private final TestPilotProperties props;

    public WebSocketConfig(UpdateEvents events, TestPilotProperties props) {
        this.events = events;
        this.props = props;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(events, "/ws/updates").setAllowedOrigins(props.frontendUrl());
    }
}
