package net.bombonato.olympus.registry.deploy;

/** Lifecycle state of a hosted module deployment. */
public enum DeploymentStatus {
    INSTALLING,
    UPDATING,
    RUNNING,
    STOPPED,
    FAILED,
    UNKNOWN
}
