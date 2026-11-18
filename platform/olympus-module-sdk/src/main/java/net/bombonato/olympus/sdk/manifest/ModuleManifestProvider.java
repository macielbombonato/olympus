package net.bombonato.olympus.sdk.manifest;

/**
 * The one bean a module must declare: its manifest. The SDK serves it, derives the public paths of the security
 * chain from it and checks every {@code @RequiresPermission} key against it.
 */
@FunctionalInterface
public interface ModuleManifestProvider {

    ModuleManifest manifest();
}
