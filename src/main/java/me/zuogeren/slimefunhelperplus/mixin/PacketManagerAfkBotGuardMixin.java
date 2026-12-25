package me.zuogeren.slimefunhelperplus.mixin;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import me.matl114.events.PacketManager;
import me.zuogeren.slimefunhelperplus.module.afkbot.AfkBotConnections;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 宿主 {@link PacketManager} 使用非线程安全的全局单连接队列；
 * 挂机小号的独立连接必须跳过该队列，避免多个 Netty 线程并发写坏 {@code observerQueue} 并串包。
 */
@Mixin(value = PacketManager.class, remap = false)
public abstract class PacketManagerAfkBotGuardMixin {

    @Inject(
            method =
                    "handleQueueOutPacket(Lnet/minecraft/network/protocol/Packet;Ljava/util/function/BiConsumer;Lnet/minecraft/network/Connection;)Z",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$bypassAfkBotOut(
            Packet<?> packet,
            BiConsumer<Packet<?>, Boolean> callback,
            Connection connection,
            CallbackInfoReturnable<Boolean> cir) {
        if (AfkBotConnections.isBotConnection(connection)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
            method =
                    "handleQueueInPacket(Lnet/minecraft/network/protocol/Packet;Ljava/util/function/Consumer;Lnet/minecraft/network/Connection;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$bypassAfkBotIn(
            Packet<?> packet,
            Consumer<Packet<?>> callback,
            Connection connection,
            CallbackInfo ci) {
        if (AfkBotConnections.isBotConnection(connection)) {
            callback.accept(packet);
            ci.cancel();
        }
    }
}
