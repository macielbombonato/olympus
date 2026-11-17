package net.bombonato.olympus.auth.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminPasswordRequest(@NotBlank @Size(min = 8, max = 200) String newPassword) {
}
