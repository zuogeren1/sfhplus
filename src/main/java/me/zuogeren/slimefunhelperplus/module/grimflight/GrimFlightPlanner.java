package me.zuogeren.slimefunhelperplus.module.grimflight;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Predicate;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * GrimFlight 的最小连续潜行循环规划器。
 *
 * <p>每个周期只做三件事：
 * <ol>
 *   <li>伪造踩到实心方块顶面，再发一次只改 onGround 的状态包，存下 onGroundUncertain；</li>
 *   <li>如果玩家按着方向键且附近有边缘，就在同一窗口里伪造两次潜行贴边移动
 *       （越过边缘 → 往回挪 0.004），让 SneakingEstimator 存下隐藏水平速度；</li>
 *   <li>传送确认后只设置一次速度并正常走原版 travel：水平吃隐藏速度，竖直置 0 吃 ground uncertainty。</li>
 * </ol>
 *
 * <p>不再做自动找“干净区域/原版可站立点”的重型探针与 INIT/HOVER 交替。
 */
final class GrimFlightPlanner {
    private static final double AIR_FRICTION = 0.91D;
    private static final double OVERHANG = 0.78D;
    private static final double SHUFFLE = 0.004D;
    private static final double GLIDE_SUM = 4.0D;
    private static final double GLIDE_DECAY = 0.91D;
    // 越过边缘时脚底与方块顶面同高：玩家包围盒仍与顶面重叠 0.02 格，
    // 既满足 isAboveGround，又让脚底落在 0.0002 格的地面探测阈值内，可直接发 onGround 翻转包
    private static final double ANCHOR_HEIGHT = 0.0D;
    private static final int SEARCH_RADIUS = 48;

    /** {@code pos == null} 表示只发 onGround 状态包（StatusOnly），不改坐标。 */
    record Step(@Nullable Vec3 pos, boolean onGround, boolean sneak) {}

    record Plan(ArrayDeque<Step> steps, Vec3 velTarget, Vec3 room, int sx, int sz, boolean boost) {}

    private LocalPlayer cachedPlayer;
    private BlockPos cachedGround;
    private BlockPos cachedLedge;
    private int cachedLedgeSx;
    private int cachedLedgeSz;
    private String lastNote = "";

    String lastNote() {
        return lastNote;
    }

    @Nullable
    Plan plan(
            LocalPlayer player,
            PlayerInputUtils.Input keys,
            double speedSetting,
            boolean hoverEnabled,
            double maxBoostPerMove) {
        lastNote = "";
        if (player.onGround()) {
            return null;
        }
        if (cachedPlayer != player) {
            cachedPlayer = player;
            cachedGround = null;
            cachedLedge = null;
        }
        Vec3 vel = player.getDeltaMovement();
        // 真实移动会把竖直速度置 0，交给 onGroundUncertain 吃掉下落；上升阶段不抢，否则预测里没有可归零的向下向量
        if (vel.y > 0.0D) {
            return null;
        }

        double fwd = (keys.forward() ? 1.0D : 0.0D) - (keys.backward() ? 1.0D : 0.0D);
        double left = (keys.left() ? 1.0D : 0.0D) - (keys.right() ? 1.0D : 0.0D);
        boolean moving = fwd != 0.0D || left != 0.0D;
        double dirX = 0.0D;
        double dirZ = 0.0D;
        if (moving) {
            double sin = Mth.sin(player.getYRot() * Mth.DEG_TO_RAD);
            double cos = Mth.cos(player.getYRot() * Mth.DEG_TO_RAD);
            Vec3 norm = new Vec3(left * cos - fwd * sin, 0.0D, fwd * cos + left * sin).normalize();
            dirX = norm.x;
            dirZ = norm.z;
        }

        if (moving) {
            int signX = (int) Math.signum(dirX);
            int signZ = (int) Math.signum(dirZ);
            int sx = 0;
            int sz = 0;
            BlockPos edge = null;
            boolean xFirst = Math.abs(dirX) >= Math.abs(dirZ);
            for (int attempt = 0; attempt < 2 && edge == null; attempt++) {
                boolean useX = (attempt == 0) == xFirst;
                if (useX) {
                    if (signX == 0) {
                        continue;
                    }
                    sx = signX;
                    sz = 0;
                } else {
                    if (signZ == 0) {
                        continue;
                    }
                    sx = 0;
                    sz = signZ;
                }
                edge = cachedLedge(player, sx, sz);
                if (edge == null) {
                    edge = findLedgeBlock(player, sx, sz);
                }
            }
            if (edge == null) {
                sx = 0;
                sz = 0;
                lastNote = String.format(
                        java.util.Locale.ROOT,
                        "moving but no ledge in direction (%.2f, %.2f)",
                        dirX,
                        dirZ);
            }
            if (edge != null) {
                cachedLedge = edge;
                cachedLedgeSx = sx;
                cachedLedgeSz = sz;
                cachedGround = edge;
            }

            if (edge != null) {
                double wanted = (speedSetting / 20.0D) * (hoverEnabled ? 4.0D : (4.0D + 3.0D) / GLIDE_SUM);
                double targetSpeed = Math.min(wanted, 8.0D);
                double along = vel.x * dirX + vel.z * dirZ;
                if (along <= targetSpeed * GLIDE_DECAY) {
                    Vec3 reach = probeReach(player, vel, dirX, dirZ);
                    if (reach != null) {
                        double friction = AIR_FRICTION;
                        Vec3 room = new Vec3(
                                sx == 0
                                        ? 0.0D
                                        : Math.min(
                                                maxBoostPerMove,
                                                Math.max(0.15D, (reach.x * sx * friction - 0.03D) * friction) * 0.97D),
                                0.0D,
                                sz == 0
                                        ? 0.0D
                                        : Math.min(
                                                maxBoostPerMove,
                                                Math.max(0.15D, (reach.z * sz * friction - 0.03D) * friction) * 0.97D));
                        Plan boostPlan = new Plan(
                                new ArrayDeque<>(),
                                new Vec3(dirX * targetSpeed, 0.0D, dirZ * targetSpeed),
                                room,
                                sx,
                                sz,
                                true);
                        if (!solveBoost(player, vel, boostPlan).equals(vel)) {
                            lastNote = String.format(
                                    java.util.Locale.ROOT,
                                    "boost along=%.3f room=(%.3f,%.3f)",
                                    along,
                                    room.x,
                                    room.z);
                            ArrayDeque<Step> steps = new ArrayDeque<>(4);
                            double ex = edge.getX() + 0.5D + sx * OVERHANG;
                            double ey = edge.getY() + 1.0D + ANCHOR_HEIGHT;
                            double ez = edge.getZ() + 0.5D + sz * OVERHANG;
                            steps.add(new Step(new Vec3(ex, ey, ez), false, true));
                            steps.add(new Step(new Vec3(ex - sx * SHUFFLE, ey, ez - sz * SHUFFLE), false, true));
                            // 最后一个带位置的 tick 保持在贴边潜行步，隐藏速度盒才不会被后续预测清掉；
                            // 紧接着用两次只改 onGround 的状态包翻转，在贴边位置写入 onGroundUncertain
                            steps.add(new Step(null, true, false));
                            steps.add(new Step(null, false, false));
                            return new Plan(steps, boostPlan.velTarget(), room, sx, sz, true);
                        }
                        lastNote = "boost rejected: no forward gain";
                    }
                } else {
                    lastNote = String.format(java.util.Locale.ROOT, "at target along=%.3f", along);
                }
                if (hoverEnabled) {
                    ArrayDeque<Step> steps = new ArrayDeque<>(2);
                    addGroundPrime(steps, edge);
                    if (lastNote.isEmpty()) {
                        lastNote = "hover fallback";
                    }
                    return new Plan(steps, Vec3.ZERO, Vec3.ZERO, 0, 0, false);
                }
                return null;
            }
        }

        if (!hoverEnabled) {
            return null;
        }
        BlockPos ground = cachedGround(player);
        if (ground == null) {
            ground = findGroundAnchor(player);
        }
        if (ground == null) {
            return null;
        }
        cachedGround = ground;
        ArrayDeque<Step> steps = new ArrayDeque<>(2);
        addGroundPrime(steps, ground);
        if (lastNote.isEmpty()) {
            lastNote = moving ? "hover fallback" : "no movement keys";
        }
        return new Plan(steps, Vec3.ZERO, Vec3.ZERO, 0, 0, false);
    }

    Vec3 commitVelocity(LocalPlayer player, Plan plan) {
        Vec3 current = player.getDeltaMovement();
        if (!plan.boost()) {
            return new Vec3(current.x, 0.0D, current.z);
        }
        Vec3 boosted = solveBoost(player, current, plan);
        return new Vec3(boosted.x, 0.0D, boosted.z);
    }

    private static void addGroundPrime(ArrayDeque<Step> steps, BlockPos block) {
        Vec3 topCenter = new Vec3(block.getX() + 0.5D, block.getY() + 1.0D, block.getZ() + 0.5D);
        steps.add(new Step(topCenter, true, false));
        steps.add(new Step(null, false, false));
    }

    @Nullable
    private BlockPos cachedLedge(LocalPlayer player, int sx, int sz) {
        if (cachedLedge == null || (cachedLedgeSx != sx || cachedLedgeSz != sz)) {
            return null;
        }
        BlockPos base = player.blockPosition();
        if (cachedLedge.distSqr(base) > 64.0D * 64.0D) {
            return null;
        }
        return isLedge(player.level(), cachedLedge, sx, sz) ? cachedLedge : null;
    }

    @Nullable
    private BlockPos cachedGround(LocalPlayer player) {
        if (cachedGround == null || cachedGround.distSqr(player.blockPosition()) > 64.0D * 64.0D) {
            return null;
        }
        return isGroundAnchor(player.level(), cachedGround) ? cachedGround : null;
    }

    private Vec3 solveBoost(LocalPlayer player, Vec3 current, Plan plan) {
        double dx = plan.sx() * Math.clamp((plan.velTarget().x - current.x) * plan.sx(), 0.0D, plan.room().x);
        double dz = plan.sz() * Math.clamp((plan.velTarget().z - current.z) * plan.sz(), 0.0D, plan.room().z);
        for (double part = 1.0D; part > 0.1D; part -= 0.25D) {
            Vec3 candidate = new Vec3(current.x + dx * part, current.y, current.z + dz * part);
            Vec3 reached = probeReach(player, candidate, candidate.x, candidate.z);
            if (reached != null
                    && (dx == 0.0D || Math.abs(reached.x - candidate.x) < 1.0E-7D)
                    && (dz == 0.0D || Math.abs(reached.z - candidate.z) < 1.0E-7D)) {
                return candidate;
            }
        }
        return current;
    }

    @Nullable
    private Vec3 probeReach(LocalPlayer player, Vec3 vel, double dx, double dz) {
        AABB box = player.getDimensions(Pose.STANDING).makeBoundingBox(player.position());
        Vec3 wanted = new Vec3(vel.x + dx * 0.13D, vel.y, vel.z + dz * 0.13D);
        Vec3 moved = Entity.collideBoundingBox(player, wanted, box, player.level(), List.of());
        boolean blockedX = Math.abs(moved.x - wanted.x) > 1.0E-7D;
        boolean blockedZ = Math.abs(moved.z - wanted.z) > 1.0E-7D;
        if (blockedX || blockedZ) {
            Vec3 raised = Entity.collideBoundingBox(
                    player,
                    new Vec3(wanted.x, 0.0D, wanted.z),
                    box.move(0.0D, player.maxUpStep(), 0.0D),
                    player.level(),
                    List.of());
            if (raised.horizontalDistanceSqr() > moved.horizontalDistanceSqr() + 1.0E-7D) {
                return null;
            }
        }
        return new Vec3(blockedX ? 0.0D : vel.x, moved.y, blockedZ ? 0.0D : vel.z);
    }

    @Nullable
    private static BlockPos findGroundAnchor(LocalPlayer player) {
        Level level = player.level();
        return findBlock(player, SEARCH_RADIUS, pos -> isGroundAnchor(level, pos));
    }

    @Nullable
    private static BlockPos findLedgeBlock(LocalPlayer player, int sx, int sz) {
        if (sx == 0 && sz == 0) {
            return null;
        }
        Level level = player.level();
        return findBlock(player, SEARCH_RADIUS, pos -> isLedge(level, pos, sx, sz));
    }

    @Nullable
    private static BlockPos findBlock(LocalPlayer player, int radius, Predicate<BlockPos> test) {
        Level level = player.level();
        BlockPos center = player.blockPosition();
        for (int r = 0; r <= radius; r++) {
            for (int i = -r; i <= (r == 0 ? 0 : r - 1); i++) {
                int[][] columns = r == 0
                        ? new int[][] {{0, 0}}
                        : new int[][] {{i, -r}, {r, i}, {-i, r}, {-r, -i}};
                for (int[] offset : columns) {
                    int x = center.getX() + offset[0];
                    int z = center.getZ() + offset[1];
                    LevelChunk chunk =
                            level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
                    if (chunk == null) {
                        continue;
                    }
                    BlockPos top = new BlockPos(x, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
                    if (test.test(top)) {
                        return top;
                    }
                    if (r <= 10) {
                        for (int dy = 5; dy >= -10; dy--) {
                            BlockPos indoor = new BlockPos(x, center.getY() + dy, z);
                            if (test.test(indoor)) {
                                return indoor;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean isGroundAnchor(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.isCollisionShapeFullBlock(level, pos) || !state.getFluidState().isEmpty()) {
            return false;
        }
        Block block = state.getBlock();
        if (block.getFriction() != 0.6F || block.getSpeedFactor() != 1.0F) {
            return false;
        }
        if (!level.getBlockState(pos.above()).isAir()) {
            return false;
        }
        AABB box = new AABB(
                pos.getX() + 0.2D,
                pos.getY() + 1.0D,
                pos.getZ() + 0.2D,
                pos.getX() + 0.8D,
                pos.getY() + 2.8D,
                pos.getZ() + 0.8D);
        return level.noBlockCollision(null, box);
    }

    private static boolean isLedge(Level level, BlockPos pos, int sx, int sz) {
        if (!isGroundAnchor(level, pos)) {
            return false;
        }
        if (!level.getBlockState(pos.offset(sx, 0, sz)).isAir()) {
            return false;
        }
        double ex = pos.getX() + 0.5D + sx * OVERHANG;
        double ey = pos.getY() + 1.0D + ANCHOR_HEIGHT;
        double ez = pos.getZ() + 0.5D + sz * OVERHANG;
        AABB overhang = new AABB(ex - 0.3D, ey, ez - 0.3D, ex + 0.3D, ey + 1.8D, ez + 0.3D);
        return level.noBlockCollision(null, overhang);
    }
}
