package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    public TaskService(TaskRepository tasks) {
        this.tasks = tasks;
    }

    @Transactional(readOnly = true)
    public List<TaskResponse> list(boolean mine) {
        List<Task> found = mine
                ? tasks.findAllByCreatedByOrderByCreatedAtAscIdAsc(CurrentUser.get().userId())
                : tasks.findAllByOrderByCreatedAtAscIdAsc();
        return found.stream().map(TaskResponse::of).toList();
    }

    public TaskResponse create(String title) {
        return TaskResponse.of(tasks.saveAndFlush(new Task(title)));
    }

    public TaskResponse toggle(UUID id) {
        Task task = find(id);
        task.toggle();
        return TaskResponse.of(tasks.saveAndFlush(task));
    }

    public void delete(UUID id) {
        tasks.delete(find(id));
        tasks.flush();
    }

    private Task find(UUID id) {
        return tasks.findById(id).orElseThrow(() -> ApiProblem.notFound("Task"));
    }
}
