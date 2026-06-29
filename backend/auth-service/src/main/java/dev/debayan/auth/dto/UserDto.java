package dev.debayan.auth.dto;

import java.util.UUID;

public record UserDto(
    UUID id,
    String email,
    String displayName,
    String avatarUrl,
    boolean isActive
) {}
