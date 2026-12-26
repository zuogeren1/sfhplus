package me.zuogeren.slimefunhelperplus.util;

import net.minecraft.core.BlockPos;

/**
 * 暴露给插件挖掘修补 Mixin 的客户端交互管理器内部状态操作。
 */
public interface MultiPlayerGameModeMiningFixAccess {

    void sfhplus$invalidateCurrentMiningPos();

    void sfhplus$clearPendingDoubleBreakStartIfDifferent(BlockPos clickedPos);

    void sfhplus$flushPendingDoubleBreakStart();
}
