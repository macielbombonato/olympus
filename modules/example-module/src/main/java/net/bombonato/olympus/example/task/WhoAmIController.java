package net.bombonato.olympus.example.task;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.example.security.ExamplePermissions;
import net.bombonato.olympus.sdk.platform.PlatformClient;
import net.bombonato.olympus.sdk.platform.TenantInfo;
import net.bombonato.olympus.sdk.platform.UserProfile;
import net.bombonato.olympus.sdk.security.CurrentUser;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.security.RequiresPermission;

@RestController
@RequiresPermission(ExamplePermissions.TASK_READ)
public class WhoAmIController {

    private final PlatformClient platform;

    public WhoAmIController(PlatformClient platform) {
        this.platform = platform;
    }

    /** What the token says (no platform call). */
    @GetMapping("/whoami")
    public WhoAmI whoami() {
        OlympusPrincipal me = CurrentUser.get();
        return new WhoAmI(me.username(), me.tenantKey(), me.tenantId(), me.root(),
                me.permissions().stream().sorted().toList());
    }

    /** What the platform knows about the caller's tenant and profile, via the SDK client. */
    @GetMapping("/context")
    public PlatformContext context() {
        return new PlatformContext(platform.currentTenant(), platform.currentUser());
    }

    public record PlatformContext(TenantInfo tenant, UserProfile user) {
    }
}
