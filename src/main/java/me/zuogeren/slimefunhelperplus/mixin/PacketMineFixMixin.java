package me.zuogeren.slimefunhelperplus.mixin;

import java.util.Objects;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.modules.mine.PacketMine;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import me.zuogeren.slimefunhelperplus.module.patches.MultiPlayerGameModeMiningFixAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 修正宿主 {@link PacketMine} 与双挖协作时的状态串扰：
 * <ol>
 *   <li>开启「单击仅挖一次」且前一个目标已被锁定后，切到新方块前先失效旧主挖掘位，
 *       避免放回旧方块后点击新方块时把旧位置误交给双挖并吞掉新方块点击；</li>
 *   <li>左键空挥或点到空气时保留 {@code lastMinePos}，避免已锁定位置在空挥后被重新发包破坏；</li>
 *   <li>在每刻推进主挖掘前派发双挖顺延到下一刻的 {@code START}，且主目标被单次锁定阻断时
 *       仍继续驱动 {@code autoToolDoubleBreak} 完成备用双挖位。</li>
 * </ol>
 */
@Mixin(value = PacketMine.class, remap = false)
public abstract class PacketMineFixMixin {

    @Shadow
    @Final
    public FlagRef mineOnce;

    @Shadow
    @Final
    public FlagRef autoToolDoubleBreak;

    @Shadow
    @Final
    public EnumRef<GhostHandMode> ghostHand;

    @Shadow
    @Final
    public FlagRef groundDeceive;

    @Shadow
    @Final
    public EnumRef<MultiTaskMode> eatingAbort;

    @Shadow
    BlockPos lastMinePos;

    @Shadow
    private boolean delayMine;

    @Shadow
    public abstract BlockPos getCurrentMiningPos();

    @Shadow
    public abstract boolean isMineOnceBlocked(BlockPos pos);

    @Unique
    @Nullable
    private BlockPos sfhplus$preservedLastMinePos;

    @Inject(method = "onMineBlockAction(Lme/matl114/events/Event;)V", at = @At("HEAD"))
    private void sfhplus$beforeMineBlockAction(Event<HitResult> event, CallbackInfo ci) {
        this.sfhplus$preservedLastMinePos = null;
        if (!(event.context instanceof BlockHitResult hitResult)) {
            return;
        }
        boolean mineOnceFix = HostPatchesModule.isPacketMineOnceFixEnabled();
        boolean doubleBreakNextTick = HostPatchesModule.isDoubleBreakNextTickStartEnabled();
        if (!mineOnceFix && !doubleBreakNextTick) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        BlockPos hitPos = hitResult.getBlockPos().immutable();
        boolean invalidTarget = hitResult.getType() != HitResult.Type.BLOCK
                || mc.level == null
                || mc.level.getBlockState(hitPos).isAir();
        if (invalidTarget) {
            if (mineOnceFix) {
                this.sfhplus$preservedLastMinePos = this.lastMinePos;
            }
            return;
        }
        if (doubleBreakNextTick && mc.gameMode != null) {
            ((MultiPlayerGameModeMiningFixAccess) mc.gameMode)
                    .sfhplus$clearPendingDoubleBreakStartIfDifferent(hitPos);
        }
        if (!mineOnceFix) {
            return;
        }
        PacketMine self = (PacketMine) (Object) this;
        if (self.isActive()
                && this.mineOnce.get()
                && this.lastMinePos != null
                && !Objects.equals(hitPos, this.lastMinePos)
                && Objects.equals(getCurrentMiningPos(), this.lastMinePos)
                && mc.gameMode != null) {
            ((MultiPlayerGameModeMiningFixAccess) mc.gameMode).sfhplus$invalidateCurrentMiningPos();
        }
    }

    @Inject(method = "onMineBlockAction(Lme/matl114/events/Event;)V", at = @At("RETURN"))
    private void sfhplus$afterMineBlockAction(Event<HitResult> event, CallbackInfo ci) {
        if (this.sfhplus$preservedLastMinePos != null) {
            this.lastMinePos = this.sfhplus$preservedLastMinePos;
            this.sfhplus$preservedLastMinePos = null;
        }
    }

    @Inject(method = "onTick()V", at = @At("HEAD"))
    private void sfhplus$flushPendingStartBeforeTick(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode != null) {
            ((MultiPlayerGameModeMiningFixAccess) mc.gameMode).sfhplus$flushPendingDoubleBreakStart();
        }
    }

    @Inject(method = "onTick()V", at = @At("RETURN"))
    private void sfhplus$tickDoubleBreakGhostHandWhenMainBlocked(CallbackInfo ci) {
        if (!HostPatchesModule.isPacketMineOnceFixEnabled()) {
            return;
        }
        PacketMine self = (PacketMine) (Object) this;
        Minecraft mc = Minecraft.getInstance();
        if (!self.isActive()
                || mc.player == null
                || mc.level == null
                || mc.gameMode == null
                || this.delayMine
                || !this.autoToolDoubleBreak.get()
                || this.eatingAbort.get().isMultiTask(mc.player)) {
            return;
        }
        BlockPos currentPos = getCurrentMiningPos();
        if (!isMineOnceBlocked(currentPos)) {
            return;
        }
        if (PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos() != null) {
            MineExtra.INSTANCE.tickGhostHandDoubleBreak(null, this.ghostHand.get(), this.groundDeceive.get());
        }
    }
}
