package me.zuogeren.slimefunhelperplus.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.serialization.Codec;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.events.Event;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.modules.task.ServerStorage;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.hacks.utils.world.BlockStorage;
import me.matl114.utils.Debug;
import me.matl114.utils.collections.MutableEntry;
import me.matl114.utils.world.BlockLocation;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 修正宿主 {@link ChestHistory} 持久化缓存的三处上游缺陷：
 * <ol>
 *   <li>{@code onLoad} 解码 {@code Entry.CODEC} 时补传服务端 {@link HolderLookup.Provider}，
 *       避免含附魔、附魔书、旗帜图案、锻造纹饰等动态注册表组件的容器在重启后静默丢失；</li>
 *   <li>{@code onSave} 隔离单个容器的编码异常，防止一个异常条目中断整批保存；</li>
 *   <li>{@code onTick} 校验双箱时要求两半所在区块均已加载，避免跨区块大箱子在边界未加载时被误删缓存。</li>
 * </ol>
 */
@Mixin(value = ChestHistory.class, remap = false)
public abstract class ChestHistoryPersistenceFixMixin {

    @Shadow
    @Final
    private ConcurrentHashMap<ContainerPosition, MutableEntry<Block, ChestHistory.Entry>> screens;

    @Shadow
    @Final
    private List<ChestHistory.Entry> virtualScreens;

    @Inject(method = "onLoad(Lme/matl114/events/Event;)V", at = @At("HEAD"), cancellable = true)
    private void sfhplus$loadWithRegistryLookup(Event<ServerStorage.Meta> metaLoad, CallbackInfo ci) {
        if (!HostPatchesModule.isChestHistoryPersistenceFixEnabled()) {
            return;
        }
        List<BlockStorage> blockStorageList = metaLoad.context.toBlockList();
        HolderLookup.Provider lookup = sfhplus$resolveLookup(metaLoad);
        CompletableFuture.runAsync(() -> {
            for (BlockStorage blockStorage : blockStorageList) {
                if (!blockStorage.contains(ChestHistory.KEY_INV_STORAGE)) {
                    continue;
                }
                ChestHistory.Entry entry = null;
                if (lookup != null) {
                    try {
                        entry = blockStorage.get(ChestHistory.KEY_INV_STORAGE, ChestHistory.Entry.CODEC, lookup);
                    } catch (Throwable ignored) {
                        entry = null;
                    }
                }
                if (entry == null) {
                    try {
                        entry = blockStorage.get(ChestHistory.KEY_INV_STORAGE, ChestHistory.Entry.CODEC);
                    } catch (Throwable ignored) {
                        entry = null;
                    }
                }
                if (entry != null) {
                    if (entry.getContainerPosition().isPresent()) {
                        ContainerPosition containerPosition = entry.getContainerPosition().get();
                        Block chestType = entry.getChestType().orElse(Blocks.AIR);
                        // 仅在尚未写入新快照时填充，避免异步读盘覆盖玩家进服瞬间刚打开的容器记录
                        screens.putIfAbsent(containerPosition, new MutableEntry<>(chestType, entry));
                    } else {
                        synchronized (virtualScreens) {
                            virtualScreens.add(entry);
                        }
                    }
                }
            }
        });
        ci.cancel();
    }

    @WrapOperation(
            method = "onSave(Lme/matl114/events/Event;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/matl114/hacks/utils/world/BlockStorage;put(Ljava/lang/String;Ljava/lang/Object;Lcom/mojang/serialization/Codec;Lnet/minecraft/core/HolderLookup$Provider;)V"))
    private void sfhplus$isolatePerContainerSaveError(
            BlockStorage instance,
            String key,
            Object val,
            Codec<Object> codec,
            HolderLookup.Provider lookup,
            Operation<Void> original) {
        if (!HostPatchesModule.isChestHistoryPersistenceFixEnabled()) {
            original.call(instance, key, val, codec, lookup);
            return;
        }
        try {
            original.call(instance, key, val, codec, lookup);
        } catch (Throwable t) {
            Debug.info("[SFH+] 保存容器缓存失败 (" + instance.getPos().toShortString() + "): " + t.getMessage());
        }
    }

    @WrapOperation(
            method = "onTick()V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/matl114/utils/world/ContainerPosition;isInRenderRange(Lme/matl114/utils/world/BlockLocation;D)Z"))
    private boolean sfhplus$requireBothChunksLoadedForDoubleChest(
            ContainerPosition instance,
            BlockLocation location,
            double distance,
            Operation<Boolean> original) {
        if (!HostPatchesModule.isChestHistoryPersistenceFixEnabled()) {
            return original.call(instance, location, distance);
        }
        if (!original.call(instance, location, distance)) {
            return false;
        }
        if (instance.isDouble()) {
            BlockPos first = instance.getFirst().getPos();
            BlockPos second = instance.getSecond().getPos();
            if (!WorldUtils.isServerChunkLoaded(first.getX() >> 4, first.getZ() >> 4)
                    || !WorldUtils.isServerChunkLoaded(second.getX() >> 4, second.getZ() >> 4)) {
                return false;
            }
        }
        return true;
    }

    @Unique
    @Nullable
    private static HolderLookup.Provider sfhplus$resolveLookup(Event<ServerStorage.Meta> metaLoad) {
        try {
            Object arg = metaLoad.getArgs(1);
            if (arg instanceof HolderLookup.Provider provider) {
                return provider;
            }
        } catch (Throwable ignored) {
        }
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener conn = client != null ? client.getConnection() : null;
        return conn != null ? conn.registryAccess() : null;
    }
}
