package net.bombonato.olympus.auth.security;

import java.util.Collection;
import java.util.Set;

/** One group as seen by {@link PermissionResolver}. Status {@code ACTIVE} is the only contributing state. */
public record GroupAccess(String status, boolean root, Set<String> permissions) {
}
