package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tasks")
public class TaskController {

    private final TaskStore store;

    public TaskController(TaskStore store) {
        this.store = store;
    }

    @GetMapping
    @PreAuthorize("@examplePerm.has('EXAMPLE_TASK_READ')")
    public List<Task> list() {
        return store.list(Claims.tenant());
    }

    @PostMapping
    @PreAuthorize("@examplePerm.has('EXAMPLE_TASK_WRITE')")
    public ResponseEntity<Task> create(@Valid @RequestBody CreateTaskRequest request) {
        Task task = store.create(Claims.tenant(), Claims.username(), request.title().trim());
        return ResponseEntity.status(HttpStatus.CREATED).body(task);
    }

    @PatchMapping("/{id}/toggle")
    @PreAuthorize("@examplePerm.has('EXAMPLE_TASK_WRITE')")
    public Task toggle(@PathVariable UUID id) {
        return store.toggle(Claims.tenant(), id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@examplePerm.has('EXAMPLE_TASK_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        store.delete(Claims.tenant(), id);
        return ResponseEntity.noContent().build();
    }
}
