package net.bombonato.olympus.sdk.security;

/**
 * SpEL helper registered as bean {@code perm}, for cases {@link RequiresPermission} cannot express:
 * {@code @PreAuthorize("@perm.has('BILLING_INVOICE_READ') or @perm.has('BILLING_ADMIN')")}. Root passes.
 */
public class PermissionChecker {

    public boolean has(String permission) {
        return CurrentUser.find().map(p -> p.has(permission)).orElse(false);
    }

    public boolean any(String... permissions) {
        return CurrentUser.find().map(p -> {
            for (String permission : permissions) {
                if (p.has(permission)) {
                    return true;
                }
            }
            return false;
        }).orElse(false);
    }

    public boolean root() {
        return CurrentUser.find().map(OlympusPrincipal::root).orElse(false);
    }
}
