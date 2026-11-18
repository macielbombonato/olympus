package net.bombonato.olympus.sdk.security;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;

/**
 * Fails startup unless every module endpoint outside the public paths declares its access rule
 * ({@link RequiresPermission}, or {@code @PreAuthorize} for composite rules), and every {@code @RequiresPermission}
 * key is declared in the manifest. Spring's own handlers (error page, actuator) are not module endpoints.
 */
public class EndpointPermissionVerifier implements SmartInitializingSingleton {

    private final ApplicationContext context;
    private final ModuleManifest manifest;
    private final List<String> publicPaths;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public EndpointPermissionVerifier(ApplicationContext context, ModuleManifest manifest, List<String> publicPaths) {
        this.context = context;
        this.manifest = manifest;
        this.publicPaths = List.copyOf(publicPaths);
    }

    @Override
    public void afterSingletonsInstantiated() {
        Set<String> declared = manifest.permissionKeys();
        List<String> problems = new ArrayList<>();
        for (RequestMappingHandlerMapping mapping : context.getBeansOfType(RequestMappingHandlerMapping.class).values()) {
            mapping.getHandlerMethods().forEach((info, handler) -> check(info, handler, declared, problems));
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Olympus module endpoints violate the access rules:\n  - "
                    + String.join("\n  - ", problems));
        }
    }

    private void check(RequestMappingInfo info, HandlerMethod handler, Set<String> declared, List<String> problems) {
        Class<?> type = handler.getBeanType();
        if (type.getName().startsWith("org.springframework.")) {
            return;
        }
        String where = type.getSimpleName() + "#" + handler.getMethod().getName() + " " + info.getPatternValues();
        RequiresPermission required = RequiresPermissionInterceptor.find(handler.getMethod(), type);
        if (required != null) {
            if (required.value().length == 0) {
                problems.add(where + ": @RequiresPermission without keys");
            }
            Arrays.stream(required.value()).filter(key -> !declared.contains(key))
                    .forEach(key -> problems.add(where + ": permission " + key + " is not declared in the manifest"));
            return;
        }
        if (hasAnnotation(handler, PreAuthorize.class) || hasAnnotation(handler, PostAuthorize.class)) {
            return;
        }
        if (!isPublic(info.getPatternValues())) {
            problems.add(where + ": no @RequiresPermission (every non-public endpoint must require a permission)");
        }
    }

    private boolean isPublic(Collection<String> patterns) {
        return !patterns.isEmpty() && patterns.stream()
                .allMatch(pattern -> publicPaths.stream().anyMatch(open -> matcher.match(open, pattern)));
    }

    private static boolean hasAnnotation(HandlerMethod handler, Class<? extends Annotation> annotation) {
        return AnnotatedElementUtils.hasAnnotation(handler.getMethod(), annotation)
                || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), annotation);
    }
}
