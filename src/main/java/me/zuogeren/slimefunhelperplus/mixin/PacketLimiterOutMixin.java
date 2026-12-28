package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketStorage;
import me.zuogeren.slimefunhelperplus.module.packetlimiter.PacketLimiterModule;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在宿主 {@link PacketManager} 全部出站层（含 {@code Blink} 等兜底层）完成放行、真正写出到
 * Netty 连接前接入 {@link PacketLimiterModule}，统一控速原版、打印机、Tweakeroo 及 Via 合成包。
 */
@Mixin(value = PacketManager.class, remap = false)
public abstract class PacketLimiterOutMixin {
    @Unique
    private static final ThreadLocal<Boolean> SFHPLUS$DRAINING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Shadow
    private static void writeBatch(List<PacketStorage.Send> batch, Connection conn) {
        throw new AssertionError();
    }

    @Inject(
            method = "writeBatch(Ljava/util/List;Lnet/minecraft/network/Connection;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void sfhplus$limitOutboundBatch(
            List<PacketStorage.Send> batch, Connection conn, CallbackInfo ci) {
        if (Boolean.TRUE.equals(SFHPLUS$DRAINING.get()) || batch == null || batch.isEmpty() || conn == null) {
            return;
        }
        PacketLimiterModule module = PacketLimiterModule.INSTANCE;
        if (module == null) {
            return;
        }
        if (module.engine().onOutboundBatch(batch, conn, PacketLimiterOutMixin::sfhplus$writeRawBatch)) {
            ci.cancel();
        }
    }

    @Unique
    private static void sfhplus$writeRawBatch(List<PacketStorage.Send> batch, Connection conn) {
        if (batch == null || batch.isEmpty() || conn == null || !conn.isConnected()) {
            return;
        }
        SFHPLUS$DRAINING.set(Boolean.TRUE);
        try {
            writeBatch(batch, conn);
        } finally {
            SFHPLUS$DRAINING.set(Boolean.FALSE);
        }
    }
}
