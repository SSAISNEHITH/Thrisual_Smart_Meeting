package com.example.meetingminutes.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {}

    public record UserDto(String id, String email, String displayName) {}

    public record AuthStatusResponse(boolean hasUsers, boolean authenticated, UserDto user, String csrfToken) {}

    public record RegisterRequest(
            @NotBlank(message = "Email is required.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 254)
            String email,

            @NotBlank(message = "Display name is required.")
            @Size(min = 2, max = 80, message = "Display name must be between 2 and 80 characters.")
            String displayName,

            @NotBlank(message = "Password is required.")
            @Size(min = 10, max = 128, message = "Password must be at least 10 characters long.")
            String password
    ) {}

    public record LoginRequest(
            @NotBlank(message = "Email is required.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 254)
            String email,

            @NotBlank(message = "Password is required.")
            @Size(max = 128)
            String password
    ) {}

    public record AuthResponse(UserDto user, String csrfToken) {}
}
