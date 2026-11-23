package net.bombonato.olympus.sdk.security;

import java.lang.reflect.Method;
import java.util.List;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.Pointcut;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.AccessDeniedException;

/** Enforces {@link RequiresPermission} on Spring beans (controllers, services). */
public class RequiresPermissionInterceptor implements MethodInterceptor {

    public static Pointcut pointcut() {
        return new ComposablePointcut(new AnnotationMatchingPointcut(RequiresPermission.class, true))
                .union(new AnnotationMatchingPointcut(null, RequiresPermission.class, true));
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Class<?> targetClass = invocation.getThis() == null ? invocation.getMethod().getDeclaringClass()
                : AopUtils.getTargetClass(invocation.getThis());
        RequiresPermission required = find(AopUtils.getMostSpecificMethod(invocation.getMethod(), targetClass), targetClass);
        if (required != null) {
            OlympusPrincipal caller = CurrentUser.find().orElseThrow(() -> new AccessDeniedException("Access denied"));
            List<String> keys = List.of(required.value());
            boolean allowed = required.any() ? caller.hasAny(keys) : caller.hasAll(keys);
            if (!allowed) {
                throw new AccessDeniedException("Access denied");
            }
        }
        return invocation.proceed();
    }

    public static RequiresPermission find(Method method, Class<?> type) {
        RequiresPermission onMethod = AnnotatedElementUtils.findMergedAnnotation(method, RequiresPermission.class);
        return onMethod != null ? onMethod : AnnotatedElementUtils.findMergedAnnotation(type, RequiresPermission.class);
    }
}
