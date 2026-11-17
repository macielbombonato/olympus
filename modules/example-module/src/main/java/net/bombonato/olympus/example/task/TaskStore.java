package net.bombonato.olympus.example.task;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.example.web.ApiProblemException;

@Component
public class TaskStore {

    private final ConcurrentMap<String, ConcurrentMap<UUID, Task>> tasks = new ConcurrentHashMap<>();

    public List<Task> list(String tenant) {
        return bucket(tenant).values().stream()
                .sorted(Comparator.comparing(Task::createdAt).thenComparing(Task::id))
                .toList();
    }

    public Task create(String tenant, String username, String title) {
        Task task = new Task(UUID.randomUUID(), title, false, username, Instant.now());
        bucket(tenant).put(task.id(), task);
        return task;
    }

    public Task toggle(String tenant, UUID id) {
        ConcurrentMap<UUID, Task> map = bucket(tenant);
        synchronized (map) {
            Task existing = map.get(id);
            if (existing == null) {
                throw new ApiProblemException(HttpStatus.NOT_FOUND, "Task not found");
            }
            Task updated = new Task(existing.id(), existing.title(), !existing.done(), existing.createdBy(), existing.createdAt());
            map.put(id, updated);
            return updated;
        }
    }

    public void delete(String tenant, UUID id) {
        if (bucket(tenant).remove(id) == null) {
            throw new ApiProblemException(HttpStatus.NOT_FOUND, "Task not found");
        }
    }

    private ConcurrentMap<UUID, Task> bucket(String tenant) {
        if (tenant == null || tenant.isBlank()) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "tenant claim is required");
        }
        return tasks.computeIfAbsent(tenant, key -> new ConcurrentHashMap<>());
    }
}
