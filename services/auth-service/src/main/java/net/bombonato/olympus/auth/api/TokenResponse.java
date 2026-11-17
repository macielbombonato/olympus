package net.bombonato.olympus.auth.api;

public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn, Me user) {
}
