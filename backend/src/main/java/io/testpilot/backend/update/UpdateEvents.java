package io.testpilot.backend.update;

import io.testpilot.backend.user.AppUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket {@code /ws/updates}: tells the dashboard of a project's owner the moment a new update
 * has been analysed, e.g. {@code {"type":"update","projectId":3,"updateId":41,"mode":"SELECTIVE"}}.
 * The dashboard then reloads the history. Only the signed-in owner's sessions receive the event.
 */
@Component
public class UpdateEvents extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(UpdateEvents.class);

    private final Map<WebSocketSession, Long> sessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (session.getPrincipal() instanceof UsernamePasswordAuthenticationToken t && t.getPrincipal() instanceof AppUser u) {
            sessions.put(session, u.id());
        } else {
            session.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    public void publish(long ownerId, String json) {
        sessions.forEach((session, userId) -> {
            if (userId == ownerId && session.isOpen()) {
                try {
                    synchronized (session) {
                        session.sendMessage(new TextMessage(json));
                    }
                } catch (IOException e) {
                    log.debug("WebSocket send failed: {}", e.getMessage());
                }
            }
        });
    }

    int openSessions() {
        return sessions.size();
    }
}
