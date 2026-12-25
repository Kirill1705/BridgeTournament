package thor.bridge_tournament.web;

import jakarta.servlet.http.Cookie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.WebUtils;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** One read-only subscription per tab. Only invalidations travel over the socket. */
@Component
public class DirectorUpdates extends TextWebSocketHandler implements HandshakeInterceptor {
    public static final String PATH = "/api/director/live";
    private static final String WATCH = "directorWatch";
    private static final Logger LOG = LoggerFactory.getLogger(DirectorUpdates.class);
    private final Map<WebSocketSession, Watch> sessions = new ConcurrentHashMap<>();
    private final WebAccounts accounts;

    public DirectorUpdates(WebAccounts accounts) {
        this.accounts = accounts;
    }

    public int connections() {
        return sessions.size();
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servlet) ||
                !(SecurityContextHolder.getContext().getAuthentication().getPrincipal()
                        instanceof DeviceAuthentication.Principal principal)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        String path = request.getURI().getPath();
        UUID tournamentId;
        try {
            tournamentId = PATH.equals(path) ? null : UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        } catch (IllegalArgumentException error) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        Cookie device = WebUtils.getCookie(servlet.getServletRequest(), AuthController.DEVICE);
        UUID actor = principal.userId();
        byte[] sessionHash = device == null ? null : WebSecrets.hash(device.getValue());
        if (sessionHash == null || !accounts.canWatch(sessionHash, actor, tournamentId)) {
            LOG.warn("web_live_denied actor_id={} tournament_id={}", actor, tournamentId);
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(WATCH, new Watch(actor, tournamentId, sessionHash));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception error) {
        if (error != null) LOG.warn("web_live_handshake_failed error={}", error.getClass().getSimpleName());
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        Watch watch = (Watch) session.getAttributes().get(WATCH);
        LOG.info("web_live_open socket_id={} actor_id={} tournament_id={}", session.getId(), watch.actor(), watch.tournamentId());
        synchronized (session) {
            sessions.put(session, watch);
            session.sendMessage(new TextMessage("ready"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        LOG.info("web_live_closed socket_id={} code={}", session.getId(), status.getCode());
    }

    public void publish(Set<String> changes, boolean resync, boolean heartbeat) {
        sessions.forEach((session, watch) -> {
            boolean changed = resync || changes.contains(watch.key());
            if (!changed && !heartbeat) return;
            try {
                if (!accounts.canWatch(watch.sessionHash(), watch.actor(), watch.tournamentId())) {
                    LOG.info("web_live_access_revoked socket_id={} actor_id={} tournament_id={}",
                            session.getId(), watch.actor(), watch.tournamentId());
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                synchronized (session) {
                    if (session.isOpen()) session.sendMessage(new TextMessage(changed ? "changed" : "ping"));
                }
                if (changed) LOG.debug("web_live_sent socket_id={} scope={}", session.getId(), watch.key());
            } catch (IOException | RuntimeException error) {
                sessions.remove(session);
                LOG.warn("web_live_send_failed socket_id={} error={}", session.getId(), error.getClass().getSimpleName());
                try {
                    session.close(CloseStatus.SERVER_ERROR);
                } catch (IOException ignored) {
                    LOG.debug("web_live_close_failed socket_id={}", session.getId());
                }
            }
        });
    }

    private record Watch(UUID actor, UUID tournamentId, byte[] sessionHash) {
        private String key() {
            return tournamentId == null ? "index:" + actor : "desk:" + tournamentId;
        }
    }
}
