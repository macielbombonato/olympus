package net.bombonato.olympus.registry.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Navigation entry contributed by a module; {@code labelKey} is resolved in the module's i18n namespace. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MenuItem(String label, String labelKey, String path, String icon, String permission) {
}
