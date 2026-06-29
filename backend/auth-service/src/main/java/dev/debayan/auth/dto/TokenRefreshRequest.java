package dev.debayan.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record TokenRefreshRequest(
    @NotBlank(message = "refreshToken must not be blank")
    String refreshToken
) {}
