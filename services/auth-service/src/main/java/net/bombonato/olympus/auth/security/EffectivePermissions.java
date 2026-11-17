package net.bombonato.olympus.auth.security;

import java.util.Collections;
import java.util.SortedSet;
import java.util.TreeSet;

public record EffectivePermissions(boolean root, SortedSet<String> permissions) {

    public EffectivePermissions {
        TreeSet<String> copy = new TreeSet<>();
        if (permissions != null) {
            copy.addAll(permissions);
        }
        permissions = Collections.unmodifiableSortedSet(copy);
    }
}
