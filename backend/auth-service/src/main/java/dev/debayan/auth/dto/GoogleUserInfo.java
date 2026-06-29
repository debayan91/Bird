package dev.debayan.auth.dto;

public record GoogleUserInfo(
    String googleSubjectId,
    String email,
    String displayName,
    String avatarUrl
) {}
