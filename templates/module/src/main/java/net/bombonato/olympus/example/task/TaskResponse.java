package net.bombonato.olympus.example.task;

import java.time.Instant;
import java.util.UUID;

public record TaskResponse(UUID id, String title, boolean done, String createdBy, UUID createdById, Instant createdAt) {

    static TaskResponse of(Task task) {
        return new TaskResponse(task.getId(), task.getTitle(), task.isDone(), task.getCreatedByName(),
                task.getCreatedBy(), task.getCreatedAt());
    }
}
