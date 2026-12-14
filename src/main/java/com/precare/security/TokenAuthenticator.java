package com.precare.security;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.precare.auth.Repositories.UserRepository;

import io.jsonwebtoken.JwtException;

/** Turns a raw bearer token into the current user. Shared by the HTTP filter and the WebSocket handshake. */
@Component
public class TokenAuthenticator {

    private final JwtService jwtService;
    private final UserRepository users;

    public TokenAuthenticator(JwtService jwtService, UserRepository users) {
        this.jwtService = jwtService;
        this.users = users;
    }

    public Optional<CurrentUser> authenticate(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String publicId;
        try {
            publicId = jwtService.verifyAndGetSubject(token);
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
        return users.findByPublicId(publicId)
                .filter(u -> u.isActive())
                .map(u -> new CurrentUser(u.getId(), u.getPublicId(), u.getEmail(), u.getFullName(), u.getRole()));
    }
}
