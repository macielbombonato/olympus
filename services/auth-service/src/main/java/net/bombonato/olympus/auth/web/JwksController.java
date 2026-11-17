package net.bombonato.olympus.auth.web;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.auth.security.SigningKeyProvider;

@RestController
@RequestMapping("/.well-known")
public class JwksController {

    private final SigningKeyProvider keys;

    public JwksController(SigningKeyProvider keys) {
        this.keys = keys;
    }

    @GetMapping("/jwks.json")
    public Map<String, Object> jwks() {
        return keys.jwks();
    }
}
