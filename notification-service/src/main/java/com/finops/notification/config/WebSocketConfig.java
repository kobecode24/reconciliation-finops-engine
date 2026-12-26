package com.finops.notification.config;

import com.finops.common.tenant.TenantClaim;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.security.Principal;

/**
 * STOMP over WebSocket. Browsers cannot send an Authorization header with the handshake, so the
 * token comes in the STOMP CONNECT frame and is checked there. After that a client can only
 * listen to the topic of its own tenant.
 */
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtDecoder jwtDecoder;

    @Value("${app.cors.allowed-origins}")
    private String[] allowedOrigins;

    public static String topicOf(String tenant) {
        return "/topic/tenants/" + tenant;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOrigins(allowedOrigins);
        // The gateway already answers with CORS headers; two sets of them are invalid
        registry.addEndpoint("/ws").setAllowedOrigins(allowedOrigins).withSockJS().setSuppressCors(true);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                StompCommand command = headers == null ? null : headers.getCommand();
                if (command == null) {
                    return message; // heartbeat
                }
                switch (command) {
                    case CONNECT, STOMP -> headers.setUser(authenticate(headers));
                    case SUBSCRIBE -> requireOwnTopic(headers);
                    case SEND -> throw new MessageDeliveryException("Clients cannot send messages");
                    default -> { }
                }
                return message;
            }
        });
    }

    private TenantUser authenticate(StompHeaderAccessor headers) {
        String header = headers.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new MessageDeliveryException("Token missing");
        }
        try {
            Jwt jwt = jwtDecoder.decode(header.substring("Bearer ".length()));
            String tenant = TenantClaim.from(jwt.getClaims())
                    .orElseThrow(() -> new MessageDeliveryException("The token does not name one organization"));
            return new TenantUser(jwt.getSubject(), tenant);
        } catch (JwtException e) {
            throw new MessageDeliveryException("Token rejected");
        }
    }

    private static void requireOwnTopic(StompHeaderAccessor headers) {
        if (!(headers.getUser() instanceof TenantUser user)
                || !topicOf(user.tenant()).equals(headers.getDestination())) {
            throw new MessageDeliveryException("Not allowed to subscribe to " + headers.getDestination());
        }
    }

    record TenantUser(String subject, String tenant) implements Principal {
        @Override
        public String getName() {
            return subject;
        }
    }
}
