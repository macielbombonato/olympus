package net.bombonato.olympus.auth.api;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GroupRequest(
        @NotBlank @Size(max = 200) String name,
        @Size(max = 500) String description,
        List<String> permissions) {
}
