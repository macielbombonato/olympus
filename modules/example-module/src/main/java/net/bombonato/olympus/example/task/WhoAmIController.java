package net.bombonato.olympus.example.task;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.example.security.ExamplePermissions;

@RestController
public class WhoAmIController {

    @GetMapping("/whoami")
    public WhoAmI whoami() {
        var jwt = Claims.jwt();
        return new WhoAmI(
                jwt.getClaimAsString("username"),
                jwt.getClaimAsString("tenant"),
                ExamplePermissions.isRoot(jwt),
                ExamplePermissions.permissions(jwt));
    }
}
