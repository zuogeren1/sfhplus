package me.aleksilassila.litematica.printer.printer.action;

import java.util.EnumSet;
import me.aleksilassila.litematica.printer.core.action.ResourceLease;

public interface ActionPort {
    boolean isResourceHeld(ResourceLease lease);

    boolean tryAcquire(String owner, EnumSet<ResourceLease> leases, long ttlNanos);

    void releaseOwner(String owner);

    boolean isResourceHeldByOther(ResourceLease lease, String owner);
}
