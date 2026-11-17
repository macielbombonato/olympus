package net.bombonato.olympus.example.manifest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ManifestController {

    @GetMapping("/.well-known/module-manifest")
    public ModuleManifest manifest() {
        return ModuleManifest.example();
    }
}
