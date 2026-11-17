package net.bombonato.olympus.registry.service;

import java.util.Map;

/** 400 with per-field messages (rendered as {@code errors} in the problem detail). */
public class ModuleValidationException extends RuntimeException {

    private final Map<String, String> errors;

    public ModuleValidationException(Map<String, String> errors) {
        super("Validation failed: " + errors);
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> errors() {
        return errors;
    }
}
