package ru.memory.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDto {
    private AuthDto() {}

    public record Login(@NotBlank @Size(max = 50) String login,
                        @NotBlank @Size(max = 100) String password) {}

    public record Register(@NotBlank @Size(max = 52) String login,
                           @NotBlank @Size(min = 6, max = 72) String password,
                           @NotBlank @Size(max = 150) String fullName,
                           @NotBlank @Size(max = 20) String phone,
                           @Size(max = 100) String email) {}

    public record Refresh(@NotBlank @Size(max = 64) String refreshToken) {}

    public record PasswordChange(@NotBlank @Size(max = 100) String currentPassword,
                                 @NotBlank @Size(min = 6, max = 72) String newPassword) {}

    public record Account(Integer id, String login, String fullName, String role,
                          boolean blocked, boolean mustChangePassword) {}

    public record Session(String message, String token, String refreshToken,
                          String tokenType, long expiresIn, Account user) {}
}
