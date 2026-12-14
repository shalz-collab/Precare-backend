package com.precare.maya;

import java.io.IOException;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import com.precare.common.ApiException;
import com.precare.common.Json;
import com.precare.security.CurrentUser;
import com.precare.security.TokenAuthenticator;

/**
 * Real-time Ask Maya over a plain WebSocket at {@code /maya/ws?token=<access token>}.
 * Each text frame is a user message; each reply is a JSON frame {@code {"reply": ..., "latest_risk": ...}}.
 * Plain WebSocket (no STOMP) so iOS URLSessionWebSocketTask, OkHttp on Android and browsers all work.
 */
@Configuration
@EnableWebSocket
public class MayaWebSocketConfig implements WebSocketConfigurer {

    private static final Logger log = LoggerFactory.getLogger(MayaWebSocketConfig.class);
    private static final String USER_ATTR = "precare.user";

    private final TokenAuthenticator authenticator;
    private final MayaService maya;

    public MayaWebSocketConfig(TokenAuthenticator authenticator, MayaService maya) {
        this.authenticator = authenticator;
        this.maya = maya;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new Handler(), "/maya/ws")
                .addInterceptors(new AuthInterceptor())
                // Native apps send no Origin header; browsers are still gated by the token.
                .setAllowedOriginPatterns("*");
    }

    private final class AuthInterceptor implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler wsHandler, Map<String, Object> attributes) {
            String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
            return authenticator.authenticate(token).map(user -> {
                attributes.put(USER_ATTR, user);
                return true;
            }).orElseGet(() -> {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            });
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Exception exception) {
        }
    }

    private final class Handler extends TextWebSocketHandler {
        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
            CurrentUser user = (CurrentUser) session.getAttributes().get(USER_ATTR);
            if (user == null) {
                session.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            try {
                var result = maya.chat(user.id(), message.getPayload());
                session.sendMessage(new TextMessage(Json.write(MayaController.toMap(result))));
            } catch (ApiException e) {
                session.sendMessage(new TextMessage(Json.write(Map.of("error", e.getMessage()))));
            } catch (RuntimeException e) {
                log.error("Maya websocket error", e);
                session.sendMessage(new TextMessage(Json.write(Map.of("error", "Internal error"))));
            }
        }
    }
}
