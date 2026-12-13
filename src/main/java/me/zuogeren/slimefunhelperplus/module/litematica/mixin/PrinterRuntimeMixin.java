package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import me.aleksilassila.litematica.printer.integration.inventory.InventoryProvider;
import me.aleksilassila.litematica.printer.runtime.PrinterRuntime;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteChestInventoryProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 向 {@code Litematica-Printer} 的材料补货链末尾追加选区容器远程取物提供者。
 */
@Pseudo
@Mixin(value = PrinterRuntime.class, remap = false)
public abstract class PrinterRuntimeMixin {
    @ModifyArg(
            method =
                    "materialRequests()Lme/aleksilassila/litematica/printer/integration/inventory/MaterialRequestCoordinator;",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Ljava/util/List;copyOf(Ljava/util/Collection;)Ljava/util/List;"),
            index = 0,
            require = 0)
    private Collection<InventoryProvider> sfhplus$appendRemoteChestProvider(
            Collection<InventoryProvider> original) {
        List<InventoryProvider> list = new ArrayList<>(original);
        list.add(new RemoteChestInventoryProvider(((PrinterRuntime) (Object) this).actionBroker()));
        return list;
    }
}
