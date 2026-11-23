package net.bombonato.olympus.sdk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.security.access.AccessDeniedException;

import net.bombonato.olympus.sdk.testing.TenantTestSupport;

class RequiresPermissionInterceptorTest {

    private static final UUID TENANT = UUID.randomUUID();

    public static class Service {
        @RequiresPermission({"DEMO_READ", "DEMO_WRITE"})
        public String write() {
            return "written";
        }

        @RequiresPermission(value = {"DEMO_READ", "DEMO_ADMIN"}, any = true)
        public String readOrAdmin() {
            return "ok";
        }

        public String open() {
            return "open";
        }
    }

    @RequiresPermission("DEMO_READ")
    public static class ReadOnlyService {
        public String read() {
            return "read";
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(new DefaultPointcutAdvisor(RequiresPermissionInterceptor.pointcut(),
                new RequiresPermissionInterceptor()));
        return (T) factory.getProxy();
    }

    private static OlympusPrincipal user(boolean root, String... perms) {
        return new OlympusPrincipal(UUID.randomUUID(), "u", null, null, TENANT, "t", root, Set.of(perms), null, null);
    }

    @Test
    void anonymousCallerIsDenied() {
        Service service = proxy(new Service());
        assertThatThrownBy(service::write).isInstanceOf(AccessDeniedException.class);
        assertThat(service.open()).isEqualTo("open");
    }

    @Test
    void everyListedPermissionIsRequired() {
        Service service = proxy(new Service());
        TenantTestSupport.asUser(user(false, "DEMO_READ"),
                () -> assertThatThrownBy(service::write).isInstanceOf(AccessDeniedException.class));
        TenantTestSupport.asUser(user(false, "DEMO_READ", "DEMO_WRITE"),
                () -> assertThat(service.write()).isEqualTo("written"));
        TenantTestSupport.asUser(user(true), () -> assertThat(service.write()).isEqualTo("written"));
    }

    @Test
    void classLevelAnnotationGuardsEveryMethod() {
        ReadOnlyService service = proxy(new ReadOnlyService());
        assertThatThrownBy(service::read).isInstanceOf(AccessDeniedException.class);
        TenantTestSupport.asUser(user(false, "DEMO_READ"), () -> assertThat(service.read()).isEqualTo("read"));
    }

    @Test
    void anyAllowsHoldingAtLeastOneListedPermission() {
        Service service = proxy(new Service());
        assertThatThrownBy(service::readOrAdmin).isInstanceOf(AccessDeniedException.class);
        TenantTestSupport.asUser(user(false, "OTHER"),
                () -> assertThatThrownBy(service::readOrAdmin).isInstanceOf(AccessDeniedException.class));
        TenantTestSupport.asUser(user(false, "DEMO_ADMIN"),
                () -> assertThat(service.readOrAdmin()).isEqualTo("ok"));
        TenantTestSupport.asUser(user(true),
                () -> assertThat(service.readOrAdmin()).isEqualTo("ok"));
    }
}
