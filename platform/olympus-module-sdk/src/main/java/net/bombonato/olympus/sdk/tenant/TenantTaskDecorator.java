package net.bombonato.olympus.sdk.tenant;

import org.springframework.core.task.TaskDecorator;

/** Propagates {@link TenantContext} across {@code @Async} / {@code ThreadPoolTaskExecutor} threads. */
public class TenantTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        return TenantContext.wrap(runnable);
    }
}
