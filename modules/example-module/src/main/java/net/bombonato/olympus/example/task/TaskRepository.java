package net.bombonato.olympus.example.task;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Every query is limited to the current tenant by the SDK (Hibernate @TenantId); no native queries here. */
public interface TaskRepository extends JpaRepository<Task, UUID> {

    List<Task> findAllByOrderByCreatedAtAscIdAsc();

    List<Task> findAllByCreatedByOrderByCreatedAtAscIdAsc(UUID createdBy);
}
