package me.aleksilassila.litematica.printer.printer.action;

import java.util.EnumSet;
import me.aleksilassila.litematica.printer.core.action.ResourceLease;
import me.aleksilassila.litematica.printer.core.runtime.RuntimeComponent;

public final class ActionBroker implements RuntimeComponent, ActionPort {
    @Override
    public boolean isResourceHeld(ResourceLease lease) {
        return false;
    }

    @Override
    public boolean tryAcquire(String owner, EnumSet<ResourceLease> leases, long ttlNanos) {
        return false;
    }

    @Override
    public void releaseOwner(String owner) {}

    @Override
    public boolean isResourceHeldByOther(ResourceLease lease, String owner) {
        return false;
    }
}
