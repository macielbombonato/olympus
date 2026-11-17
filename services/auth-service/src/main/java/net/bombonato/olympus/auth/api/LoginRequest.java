package net.bombonato.olympus.auth.api;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(@NotBlank String username, @NotBlank String password, String tenant) {
}
