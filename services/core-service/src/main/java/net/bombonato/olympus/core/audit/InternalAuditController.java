package net.bombonato.olympus.core.audit;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.audit.AuditEvent;

@RestController
@RequestMapping("/internal/audit")
public class InternalAuditController {

    private final AuditStore store;

    public InternalAuditController(AuditStore store) {
        this.store = store;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AuditEventView ingest(@RequestBody AuditEvent event) {
        return store.save(event);
    }
}
