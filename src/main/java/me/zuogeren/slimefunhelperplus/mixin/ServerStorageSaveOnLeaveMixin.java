package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.hacks.modules.task.ServerStorage;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.RegistryAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 宿主 {@link ServerStorage#onGameLeave()} 通过守护线程池异步保存，
 * 直接退出客户端时可能在落盘完成前被 JVM 终止，导致最后 15 秒内打开或扫描的容器缓存丢失；
 * 因此在退出时同步落盘脏条目并做好空连接保护。
 */
@Mixin(value = ServerStorage.class, remap = false)
public abstract class ServerStorageSaveOnLeaveMixin {

    @Shadow
    private void onSave(RegistryAccess registryReference) {
        throw new AssertionError();
    }

    @Inject(method = "onGameLeave()V", at = @At("HEAD"), cancellable = true)
    private void sfhplus$syncSaveOnGameLeave(CallbackInfo ci) {
        if (!HostPatchesModule.isServerStorageSaveOnLeaveEnabled()) {
            return;
        }
        ServerStorage.processAsyncUpdateMapSnapshot(null);
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener conn = client != null ? client.getConnection() : null;
        RegistryAccess registry = conn != null ? conn.registryAccess() : null;
        if (registry != null) {
            try {
                onSave(registry);
            } catch (Throwable t) {
                Debug.info("[SFH+] 退出同步保存容器缓存失败: " + t.getMessage());
            }
        }
        ci.cancel();
    }
}
