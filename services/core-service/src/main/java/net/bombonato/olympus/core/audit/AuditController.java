package net.bombonato.olympus.core.audit;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.web.PageResponse;

@RestController
@RequestMapping("/audit")
public class AuditController {

    private final AuditStore store;

    public AuditController(AuditStore store) {
        this.store = store;
    }

    @GetMapping
    @PreAuthorize("@perm.has('AUDIT_LIST')")
    public PageResponse<AuditEventView> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String entity,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String tenant) {
        return store.search(CurrentUser.get(), page, size, q, entity, action, tenant);
    }
}
