package net.bombonato.olympus.example.task;

import java.time.Instant;
import java.util.UUID;

public record Task(UUID id, String title, boolean done, String createdBy, Instant createdAt) {
}
