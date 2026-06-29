package dev.debayan.auth.dto;

public record GoogleLoginResponse(
    String accessToken,
    String refreshToken,
    long expiresIn,
    UserDto user
) {}
