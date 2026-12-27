package me.zuogeren.slimefunhelperplus.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Objects;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.modules.mine.PacketMine;
import me.matl114.managers.Tasks;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import me.zuogeren.slimefunhelperplus.module.patches.MultiPlayerGameModeMiningFixAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * 协调客户端交互管理器的双挖顺延起挖与 {@link PacketMine} 单次挖掘位置清理：
 * <ol>
 *   <li>当禁用同刻多破导致切块双挖只发出了旧方块的 {@code STOP} 而提前返回取消新方块的 {@code START} 时，
 *       通过 {@link WrapMethod} 捕获完整调用结果并将新方块记录为待派发起挖目标，于下一刻（及冷却满足后）补发 {@code START}，
 *       避免单击 B 再单击 A 时 A 被吞掉且保持不同刻发包约束；</li>
 *   <li>当旧主挖掘位已被「单击仅挖一次」锁定而目标切向其他方块时，
 *       将主挖掘位失效到世界高度外的安全哨兵坐标，防止残留旧坐标被误判为双挖目标。</li>
 * </ol>
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMiningFixMixin implements MultiPlayerGameModeMiningFixAccess {

    @Unique
    private static final BlockPos SFHPLUS$INVALID_MINING_POS = new BlockPos(0, -100000, 0);

    @Unique
    private static final int SFHPLUS$PENDING_START_MAX_AGE_TICKS = 20;

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private BlockPos destroyBlockPos;

    @Shadow
    private float destroyProgress;

    @Shadow
    private GameType localPlayerMode;

    @Unique
    @Nullable
    private ClientLevel sfhplus$pendingStartLevel;

    @Unique
    @Nullable
    private BlockPos sfhplus$pendingStartPos;

    @Unique
    @Nullable
    private Direction sfhplus$pendingStartDirection;

    @Unique
    private int sfhplus$pendingStartTick;

    @Override
    @Unique
    public void sfhplus$invalidateCurrentMiningPos() {
        this.destroyBlockPos = SFHPLUS$INVALID_MINING_POS;
        this.destroyProgress = 0.0F;
    }

    @Unique
    private void sfhplus$clearPendingDoubleBreakStart() {
        this.sfhplus$pendingStartLevel = null;
        this.sfhplus$pendingStartPos = null;
        this.sfhplus$pendingStartDirection = null;
        this.sfhplus$pendingStartTick = 0;
    }

    @Override
    @Unique
    public void sfhplus$clearPendingDoubleBreakStartIfDifferent(BlockPos clickedPos) {
        if (this.sfhplus$pendingStartPos != null && !Objects.equals(this.sfhplus$pendingStartPos, clickedPos)) {
            sfhplus$clearPendingDoubleBreakStart();
        }
    }

    @WrapMethod(method = "startDestroyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z")
    private boolean sfhplus$wrapStartDestroyBlock(
            BlockPos pos, Direction direction, Operation<Boolean> original) {
        sfhplus$clearPendingDoubleBreakStart();
        if (HostPatchesModule.isPacketMineOnceFixEnabled()) {
            PacketMine packetMine = PacketMine.INSTANCE;
            if (packetMine != null
                    && packetMine.isActive()
                    && packetMine.isMineOnceBlocked(this.destroyBlockPos)
                    && !Objects.equals(pos, this.destroyBlockPos)) {
                sfhplus$invalidateCurrentMiningPos();
            }
        }
        if (!HostPatchesModule.isDoubleBreakNextTickStartEnabled()) {
            return original.call(pos, direction);
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of((MultiPlayerGameMode) (Object) this);
        MineExtra mineExtra = MineExtra.INSTANCE;
        boolean hadFailBreakBefore = !access.isFailBreakEmpty();
        BlockPos miningPosBefore = access.getCurrentMiningPos();
        int lastStopTickBefore = mineExtra != null ? mineExtra.lastFinishBreakingTick : 0;

        boolean result = original.call(pos, direction);

        if (mineExtra == null
                || this.localPlayerMode != GameType.SURVIVAL
                || this.minecraft.level == null
                || this.minecraft.player == null
                || !mineExtra.doubleBreakVanilla.get()
                || !mineExtra.canUseDoubleBreak()) {
            return result;
        }
        if (miningPosBefore == null || Objects.equals(pos, miningPosBefore)) {
            return result;
        }
        if (Objects.equals(access.getCurrentMiningPos(), pos)) {
            return result;
        }
        int nowTick = Tasks.getTick();
        boolean doubleBreakTriggered = (!hadFailBreakBefore && !access.isFailBreakEmpty())
                || (mineExtra.lastFinishBreakingTick == nowTick && lastStopTickBefore != nowTick);
        if (!doubleBreakTriggered) {
            return result;
        }
        BlockState targetState = this.minecraft.level.getBlockState(pos);
        if (targetState.isAir()
                || targetState.liquid()
                || targetState.getDestroySpeed(this.minecraft.level, pos) < 0.0F) {
            return result;
        }
        this.sfhplus$pendingStartLevel = this.minecraft.level;
        this.sfhplus$pendingStartPos = pos.immutable();
        this.sfhplus$pendingStartDirection = direction;
        this.sfhplus$pendingStartTick = nowTick;
        return result;
    }

    @Override
    @Unique
    public void sfhplus$flushPendingDoubleBreakStart() {
        BlockPos targetPos = this.sfhplus$pendingStartPos;
        if (targetPos == null) {
            return;
        }
        if (!HostPatchesModule.isDoubleBreakNextTickStartEnabled()) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        ClientLevel level = this.minecraft.level;
        if (level == null
                || level != this.sfhplus$pendingStartLevel
                || this.minecraft.player == null
                || this.localPlayerMode != GameType.SURVIVAL) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        int nowTick = Tasks.getTick();
        if (nowTick <= this.sfhplus$pendingStartTick) {
            return;
        }
        if (nowTick - this.sfhplus$pendingStartTick > SFHPLUS$PENDING_START_MAX_AGE_TICKS) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of((MultiPlayerGameMode) (Object) this);
        if (Objects.equals(access.getCurrentMiningPos(), targetPos)) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        if (!InteractExtra.INSTANCE.isWithinInteractRange(this.minecraft.player.position(), targetPos)) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        BlockState state = level.getBlockState(targetPos);
        if (state.isAir() || state.liquid() || state.getDestroySpeed(level, targetPos) < 0.0F) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        MineExtra mineExtra = MineExtra.INSTANCE;
        if (mineExtra == null) {
            sfhplus$clearPendingDoubleBreakStart();
            return;
        }
        if (mineExtra.doubleBreakVanillaConsiderCooldown.get()
                && mineExtra.getOptimMiningPacketCooldown(1) > 0) {
            return;
        }
        PacketMine packetMine = PacketMine.INSTANCE;
        boolean packetMineActive = packetMine != null && packetMine.isActive();
        if (packetMineActive) {
            if (packetMine.eatingAbort.get().isMultiTask(this.minecraft.player)) {
                return;
            }
            if (!mineExtra.canHandleMineMode(targetPos, packetMine.legalMiningMode.get())) {
                return;
            }
        }
        Direction targetDir = this.sfhplus$pendingStartDirection != null
                ? this.sfhplus$pendingStartDirection
                : Direction.UP;
        sfhplus$clearPendingDoubleBreakStart();
        access.startMiningBlock(targetPos, targetDir);
        if (packetMineActive) {
            mineExtra.handleMineMode(targetPos, packetMine.legalMiningMode.get());
        }
    }
}
