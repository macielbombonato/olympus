package net.bombonato.olympus.example.manifest;

import java.util.List;
import java.util.Map;

public record ModuleManifest(
        String key,
        String name,
        String version,
        String description,
        String routePrefix,
        String healthPath,
        Ui ui,
        List<MenuItem> menu,
        List<Permission> permissions,
        List<String> publicPaths,
        Map<String, Map<String, Map<String, String>>> i18n) {

    public record Ui(String url, String icon) {
    }

    public record MenuItem(String label, String labelKey, String path, String icon, String permission) {
    }

    public record Permission(String key, String description) {
    }

    public static ModuleManifest example() {
        return new ModuleManifest(
                "example",
                "Example Tasks",
                "1.0.0",
                "Demo plugin",
                "example",
                "/actuator/health",
                new Ui("/api/modules/example/ui/index.html", "checklist"),
                List.of(
                        new MenuItem("Tasks", "menu.tasks", "tasks", "list-check", "EXAMPLE_TASK_READ"),
                        new MenuItem("About", "menu.about", "about", "info-circle", null)),
                List.of(
                        new Permission("EXAMPLE_TASK_READ", "Read tasks"),
                        new Permission("EXAMPLE_TASK_WRITE", "Create and update tasks"),
                        new Permission("EXAMPLE_TASK_DELETE", "Delete tasks")),
                List.of("/ui/**", "/.well-known/**", "/actuator/health"),
                Map.of(
                        "en", Map.of("menu", Map.of("tasks", "Tasks", "about", "About")),
                        "pt-BR", Map.of("menu", Map.of("tasks", "Tarefas", "about", "Sobre"))));
    }
}
