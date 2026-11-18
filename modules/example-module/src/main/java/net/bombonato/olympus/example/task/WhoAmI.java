package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

public record WhoAmI(String username, String tenant, UUID tenantId, boolean root, List<String> perms) {
}
