package net.bombonato.olympus.example.security;

/** Permission keys of this module; declared in {@code ExampleManifest} and used with {@code @RequiresPermission}. */
public final class ExamplePermissions {

    public static final String TASK_READ = "EXAMPLE_TASK_READ";
    public static final String TASK_WRITE = "EXAMPLE_TASK_WRITE";
    public static final String TASK_DELETE = "EXAMPLE_TASK_DELETE";

    private ExamplePermissions() {
    }
}
