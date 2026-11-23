package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.sdk.audit.ModuleAuditRecorder;
import net.bombonato.olympus.sdk.security.CurrentUser;
import net.bombonato.olympus.sdk.web.ApiProblem;

/**
 * Tasks are shared by the users of a tenant (each one sees them according to its permissions); {@code mine} narrows
 * the list to the caller's own tasks. Rows of other tenants are invisible here, for root too.
 */
@Service
@Transactional
public class TaskService {

    private final TaskRepository tasks;
    private final ModuleAuditRecorder audit;

    public TaskService(TaskRepository tasks, ModuleAuditRecorder audit) {
        this.tasks = tasks;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<TaskResponse> list(boolean mine) {
        List<Task> found = mine
                ? tasks.findAllByCreatedByOrderByCreatedAtAscIdAsc(CurrentUser.get().userId())
                : tasks.findAllByOrderByCreatedAtAscIdAsc();
        return found.stream().map(TaskResponse::of).toList();
    }

    public TaskResponse create(String title) {
        Task saved = tasks.saveAndFlush(new Task(title));
        audit.record("Task", saved.getId(), "CREATED", "title=" + title);
        return TaskResponse.of(saved);
    }

    public TaskResponse toggle(UUID id) {
        Task task = find(id);
        task.toggle();
        Task saved = tasks.saveAndFlush(task);
        audit.record("Task", saved.getId(), "TOGGLED", "done=" + saved.isDone());
        return TaskResponse.of(saved);
    }

    public void delete(UUID id) {
        Task task = find(id);
        tasks.delete(task);
        tasks.flush();
        audit.record("Task", id, "DELETED", null);
    }

    private Task find(UUID id) {
        return tasks.findById(id).orElseThrow(() -> ApiProblem.notFound("Task"));
    }
}
