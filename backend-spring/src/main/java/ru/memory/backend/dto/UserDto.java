package ru.memory.backend.dto;

import jakarta.validation.constraints.*;

public final class UserDto {
    private UserDto() {}

    public record Create(@NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,50}") String login,
                         @NotBlank @Size(min = 3, max = 150) String fullName,
                         @NotBlank @Pattern(regexp = "ADMIN|MANAGER|CLIENT") String role,
                         @Pattern(regexp = "\\+?[0-9 ()-]{7,20}") String phone,
                         @Email @Size(max = 100) String email) {}

    public record Update(@Pattern(regexp = "[A-Za-z0-9_]{3,50}") String login,
                         @Size(min = 3, max = 150) String fullName,
                         @Pattern(regexp = "ADMIN|MANAGER|CLIENT") String role,
                         Boolean blocked, Boolean active,
                         @Pattern(regexp = "\\+?[0-9 ()-]{7,20}") String phone,
                         @Email @Size(max = 100) String email) {}

    public record Role(@NotBlank @Pattern(regexp = "ADMIN|MANAGER|CLIENT") String role) {}

    public record Reset(@Size(min = 6, max = 72) String newPassword) {}
}
