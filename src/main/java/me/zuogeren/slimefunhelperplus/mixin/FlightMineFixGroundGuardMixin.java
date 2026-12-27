package me.zuogeren.slimefunhelperplus.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.matl114.events.Event;
import me.matl114.hacks.modules.move.Flight;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 按 {@link HostPatchesModule#flightMineFixMaxGroundDistance} 限制宿主 {@link Flight}
 * 的「飞行挖掘修复」（{@code onGroundWhenMine}）的最大离地高度。
 *
 * <p>当配置值 &gt; 0 且玩家脚底到下方最近碰撞地面的距离超过该阈值（含下方悬空/虚空）时：
 * <ul>
 *   <li>跳过本次挖掘着地伪装（不把 {@code onGround} 改成 {@code true}）；</li>
 *   <li>同时清零宿主残留的 {@code mineTick} 延续计数，避免离开低空或挖掉脚下方块后仍继续发包着地；</li>
 *   <li>完整保留宿主原本的发包防踢逻辑（{@code dispatchAntiKickPacket}）。</li>
 * </ul>
 */
@Mixin(value = Flight.class, remap = false)
public abstract class FlightMineFixGroundGuardMixin {

    @Shadow
    private int mineTick;

    /** 本刻高度检查结果缓存：-1 未计算，0 超高禁止，1 在允许高度内。 */
    @Unique
    private int sfhplus$groundCheckState = -1;

    @Unique
    @Nullable
    private LocalPlayer sfhplus$currentPlayer;

    @Inject(
            method = "applyBeforeMovementPacketModify(Lme/matl114/events/Event;)V",
            at = @At("HEAD"),
            require = 0)
    private void sfhplus$prepareGroundGuard(
            Event<LegalMovementManager> movementManagerEvent, CallbackInfo ci) {
        this.sfhplus$groundCheckState = -1;
        this.sfhplus$currentPlayer = movementManagerEvent.context.playerStatus.entity;
        double maxDist = HostPatchesModule.getFlightMineFixMaxGroundDistance();
        if (maxDist <= 0.0D || this.mineTick <= 0) {
            return;
        }
        if (!sfhplus$checkWithinGroundCached(this.sfhplus$currentPlayer, maxDist)) {
            this.mineTick = 0;
        }
    }

    @ModifyExpressionValue(
            method = "applyBeforeMovementPacketModify(Lme/matl114/events/Event;)V",
            at = @At(value = "INVOKE", target = "Lme/matl114/hacks/modules/move/Flight;isInMiningAction()Z"),
            require = 0)
    private boolean sfhplus$guardMiningGroundDistance(boolean original) {
        if (!original) {
            return false;
        }
        double maxDist = HostPatchesModule.getFlightMineFixMaxGroundDistance();
        if (maxDist <= 0.0D) {
            return true;
        }
        LocalPlayer player = this.sfhplus$currentPlayer;
        if (player == null || player.getAbilities().instabuild) {
            return true;
        }
        return sfhplus$checkWithinGroundCached(player, maxDist);
    }

    @Inject(
            method = "applyBeforeMovementPacketModify(Lme/matl114/events/Event;)V",
            at = @At("RETURN"),
            require = 0)
    private void sfhplus$cleanupGroundGuard(
            Event<LegalMovementManager> movementManagerEvent, CallbackInfo ci) {
        this.sfhplus$currentPlayer = null;
        this.sfhplus$groundCheckState = -1;
    }

    @Unique
    private boolean sfhplus$checkWithinGroundCached(@Nullable LocalPlayer player, double maxDistance) {
        if (this.sfhplus$groundCheckState >= 0) {
            return this.sfhplus$groundCheckState == 1;
        }
        boolean within = sfhplus$isWithinGroundDistance(player, maxDistance);
        this.sfhplus$groundCheckState = within ? 1 : 0;
        return within;
    }

    @Unique
    private static boolean sfhplus$isWithinGroundDistance(@Nullable LocalPlayer player, double maxDistance) {
        if (player == null) {
            return false;
        }
        Level level = player.level();
        AABB playerBox = player.getBoundingBox();
        double minGroundY = playerBox.minY - maxDistance;
        // 向下多扩极小余量，避免地面顶面恰好落在 playerBox.minY - maxDistance 时因严格不等式漏检
        double searchMinY = Math.max(minGroundY - 1.0E-4D, level.getMinY() - 1.0D);
        double searchMaxY = playerBox.minY + 1.0E-4D;
        if (searchMinY >= searchMaxY) {
            return false;
        }
        AABB searchBox = new AABB(
                playerBox.minX, searchMinY, playerBox.minZ,
                playerBox.maxX, searchMaxY, playerBox.maxZ);
        for (VoxelShape shape : level.getBlockCollisions(player, searchBox)) {
            if (sfhplus$hasGroundSurfaceInShape(shape, playerBox, minGroundY, searchMaxY)) {
                return true;
            }
        }
        for (VoxelShape shape : level.getEntityCollisions(player, searchBox)) {
            if (sfhplus$hasGroundSurfaceInShape(shape, playerBox, minGroundY, searchMaxY)) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean sfhplus$hasGroundSurfaceInShape(
            VoxelShape shape, AABB playerBox, double minGroundY, double searchMaxY) {
        if (shape.isEmpty()) {
            return false;
        }
        for (AABB box : shape.toAabbs()) {
            if (box.maxX > playerBox.minX
                    && box.minX < playerBox.maxX
                    && box.maxZ > playerBox.minZ
                    && box.minZ < playerBox.maxZ
                    && box.maxY >= minGroundY - 1.0E-7D
                    && box.maxY <= searchMaxY) {
                return true;
            }
        }
        return false;
    }
}
