package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.example.security.ExamplePermissions;
import net.bombonato.olympus.sdk.security.RequiresPermission;

@RestController
@RequestMapping("/tasks")
public class TaskController {

    private final TaskService service;

    public TaskController(TaskService service) {
        this.service = service;
    }

    @GetMapping
    @RequiresPermission(ExamplePermissions.TASK_READ)
    public List<TaskResponse> list(@RequestParam(defaultValue = "false") boolean mine) {
        return service.list(mine);
    }

    @PostMapping
    @RequiresPermission(ExamplePermissions.TASK_WRITE)
    public ResponseEntity<TaskResponse> create(@Valid @RequestBody CreateTaskRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request.title().trim()));
    }

    @PatchMapping("/{id}/toggle")
    @RequiresPermission(ExamplePermissions.TASK_WRITE)
    public TaskResponse toggle(@PathVariable UUID id) {
        return service.toggle(id);
    }

    @DeleteMapping("/{id}")
    @RequiresPermission(ExamplePermissions.TASK_DELETE)
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
