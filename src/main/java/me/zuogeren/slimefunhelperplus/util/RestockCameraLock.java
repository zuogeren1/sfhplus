package me.zuogeren.slimefunhelperplus.util;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 远程取物传送期间将主摄像机坐标临时固定在玩家起跳前的眼部位置，
 * 避免往返箱子开箱时画面瞬移闪烁；同时保留视角转动与第三人称拉远逻辑。
 */
public final class RestockCameraLock {
    @Nullable
    private static volatile Vec3 lockedEyePos;
    private static int pendingUnlockTicks;

    private RestockCameraLock() {}

    public static void lock(@Nullable Vec3 eyePos) {
        if (eyePos == null) {
            return;
        }
        lockedEyePos = eyePos;
        pendingUnlockTicks = 0;
    }

    public static boolean isLocked() {
        return lockedEyePos != null;
    }

    /** 标记回传已落地，在延迟若干 tick（让实体 xo/yo/zo 与服务端同步稳定）后自动解除锁定。 */
    public static void requestUnlockAfterTicks(int ticks) {
        if (lockedEyePos == null) {
            return;
        }
        if (ticks <= 0) {
            unlockImmediate();
            return;
        }
        if (pendingUnlockTicks <= 0 || ticks < pendingUnlockTicks) {
            pendingUnlockTicks = ticks;
        }
    }

    public static void tickAutoUnlock() {
        if (lockedEyePos == null || pendingUnlockTicks <= 0) {
            return;
        }
        if (--pendingUnlockTicks <= 0) {
            lockedEyePos = null;
        }
    }

    public static void unlockImmediate() {
        lockedEyePos = null;
        pendingUnlockTicks = 0;
    }

    @Nullable
    public static Vec3 getLockedEyePosition(@Nullable Entity cameraEntity) {
        Vec3 pos = lockedEyePos;
        if (pos == null || cameraEntity == null) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || cameraEntity != mc.player) {
            return null;
        }
        return pos;
    }
}
