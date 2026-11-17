package net.bombonato.olympus.example.task;

import java.util.List;

public record WhoAmI(String username, String tenant, boolean root, List<String> perms) {
}
