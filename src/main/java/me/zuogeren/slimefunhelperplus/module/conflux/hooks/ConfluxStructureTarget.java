package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

/**
 * conflux-map 种子预测结构标点的脱敏标识（不携带任何 conflux 类型）。
 *
 * <p>不把 {@code state}（CANDIDATE / VERIFIED）或 {@code variant} 放进键里：
 * 玩家走近区块后，conflux 会把结构状态从候选升级为已验证，但地图上它仍然是同一个结构点，
 * 已完成标记必须保持生效。
 */
public record ConfluxStructureTarget(
        String worldKey, String dimensionId, String typeId, int blockX, int blockZ) {}
