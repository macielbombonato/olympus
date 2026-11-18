package net.bombonato.olympus.sdk.manifest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public manifest endpoint read by the registry. */
@RestController
public class ModuleManifestController {

    public static final String PATH = "/.well-known/module-manifest";

    private final ModuleManifest manifest;

    public ModuleManifestController(ModuleManifest manifest) {
        this.manifest = manifest;
    }

    @GetMapping(PATH)
    public ModuleManifest manifest() {
        return manifest;
    }
}
