package net.bombonato.olympus.registry.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.registry.api.dto.CatalogPermission;
import net.bombonato.olympus.registry.api.dto.InternalRoute;
import net.bombonato.olympus.registry.api.dto.UiModule;
import net.bombonato.olympus.registry.service.ModuleService;

/** Read-only views: permission catalog, frontend module list and gateway routes. */
@RestController
public class CatalogController {

    private final ModuleService service;

    public CatalogController(ModuleService service) {
        this.service = service;
    }

    @GetMapping("/permissions")
    public List<CatalogPermission> permissions() {
        return service.catalog();
    }

    @GetMapping("/ui/modules")
    public List<UiModule> uiModules() {
        return service.uiModules(CurrentUser.get());
    }

    /** Guarded by the common {@code X-Internal-Key} filter (path under {@code /internal/}). */
    @GetMapping("/internal/routes")
    public List<InternalRoute> routes() {
        return service.routes();
    }
}
