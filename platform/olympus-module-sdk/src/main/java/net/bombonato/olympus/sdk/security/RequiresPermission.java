package net.bombonato.olympus.sdk.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The caller must hold every listed permission (or at least one when {@link #any()} is {@code true}; root passes).
 * On a type it applies to every method; a method-level annotation replaces the type-level one. Denials are {@code 403}.
 * Each key must be declared in the module manifest, which is checked at startup.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequiresPermission {

    String[] value();

    /** When {@code true}, holding any one of {@link #value()} satisfies the check instead of requiring all. */
    boolean any() default false;
}
