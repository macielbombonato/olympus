package net.bombonato.olympus.registry.api.dto;

/** Entry of the permission catalog ({@code GET /permissions}). */
public record CatalogPermission(String key, String description, String source, String category) {

    public static final String CORE_SOURCE = "core";
}
