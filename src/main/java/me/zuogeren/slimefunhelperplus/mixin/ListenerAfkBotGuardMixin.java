package me.zuogeren.slimefunhelperplus.mixin;

import java.util.function.BiConsumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.ConnectionEstablish;
import me.zuogeren.slimefunhelperplus.module.afkbot.AfkBotConnections;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 隔离挂机小号连接，避免其收发包事件混入主号总线或覆盖 {@link Listener#clientConnection}。
 */
@Mixin(value = Listener.class, remap = false)
public abstract class ListenerAfkBotGuardMixin {

    @Inject(
            method =
                    "acceptS2CPacket(Lnet/minecraft/network/Connection;Lnet/minecraft/network/protocol/Packet;)Lnet/minecraft/network/protocol/Packet;",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$bypassAfkBotAccept(
            Connection connection,
            Packet<?> packet,
            CallbackInfoReturnable<Packet<?>> cir) {
        if (AfkBotConnections.isBotConnection(connection)) {
            cir.setReturnValue(packet);
        }
    }

    @Inject(
            method =
                    "sendC2SPacket(Lnet/minecraft/network/Connection;Lnet/minecraft/network/protocol/Packet;)Lnet/minecraft/network/protocol/Packet;",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$bypassAfkBotSend(
            Connection connection,
            Packet<?> packet,
            CallbackInfoReturnable<Packet<?>> cir) {
        if (AfkBotConnections.isBotConnection(connection)) {
            cir.setReturnValue(packet);
        }
    }

    @Inject(
            method = "onClientConnectionEstablish(Lme/matl114/events/Event;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$ignoreAfkBotEstablish(
            Event<ConnectionEstablish> event,
            CallbackInfo ci) {
        ConnectionEstablish establish = event == null ? null : event.context;
        if (establish != null && AfkBotConnections.isBotConnection(establish.connection())) {
            ci.cancel();
        }
    }

    @Inject(
            method =
                    "callPacketHandleEvent(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Ljava/util/function/BiConsumer;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$bypassAfkBotHandleEvent(
            Packet<?> instance,
            PacketListener listener,
            BiConsumer<Packet<?>, PacketListener> callback,
            CallbackInfo ci) {
        if (AfkBotConnections.isBotListener(listener)) {
            callback.accept(instance, listener);
            ci.cancel();
        }
    }
}
