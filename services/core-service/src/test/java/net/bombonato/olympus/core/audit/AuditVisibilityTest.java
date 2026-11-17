package net.bombonato.olympus.core.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.core.TestPrincipals;

class AuditVisibilityTest {

    @Test
    void nonRootIsStuckOnItsOwnTenant() {
        var user = TestPrincipals.of(UUID.randomUUID(), "default", false, CorePermission.AUDIT_LIST.name());
        AuditVisibility open = AuditVisibility.of(user, null);
        assertFalse(open.matchNone());
        assertEquals("default", open.tenantFilter());

        AuditVisibility own = AuditVisibility.of(user, " default ");
        assertFalse(own.matchNone());
        assertEquals("default", own.tenantFilter());

        AuditVisibility foreign = AuditVisibility.of(user, "acme");
        assertTrue(foreign.matchNone());
    }

    @Test
    void rootAndViewAllDataMayFilterAnyTenant() {
        var root = TestPrincipals.of(UUID.randomUUID(), "default", true);
        AuditVisibility all = AuditVisibility.of(root, null);
        assertFalse(all.matchNone());
        assertEquals("", all.tenantFilter());
        assertEquals("acme", AuditVisibility.of(root, "acme").tenantFilter());

        var viewer = TestPrincipals.of(UUID.randomUUID(), "default", false, CorePermission.USER_VIEW_ALL_DATA.name());
        assertEquals("other", AuditVisibility.of(viewer, "other").tenantFilter());
        assertEquals("", AuditVisibility.of(viewer, "  ").tenantFilter());
    }
}
