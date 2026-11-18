package net.bombonato.olympus.example.manifest;

import java.util.Map;

import org.springframework.stereotype.Component;

import net.bombonato.olympus.example.security.ExamplePermissions;
import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestProvider;

/** The module only declares data; the SDK serves it at /.well-known/module-manifest and secures the rest. */
@Component
public class ExampleManifest implements ModuleManifestProvider {

    @Override
    public ModuleManifest manifest() {
        return ModuleManifest.builder("example", "Example Tasks", "1.0.0")
                .description("Demo plugin")
                .ui("checklist")
                .menu("Tasks", "menu.tasks", "tasks", "list-check", ExamplePermissions.TASK_READ)
                .menu("About", "menu.about", "about", "info-circle", null)
                .permission(ExamplePermissions.TASK_READ, "Read tasks")
                .permission(ExamplePermissions.TASK_WRITE, "Create and update tasks")
                .permission(ExamplePermissions.TASK_DELETE, "Delete tasks")
                .i18n("en", Map.of("menu", Map.of("tasks", "Tasks", "about", "About")))
                .i18n("pt-BR", Map.of("menu", Map.of("tasks", "Tarefas", "about", "Sobre")))
                .build();
    }
}
