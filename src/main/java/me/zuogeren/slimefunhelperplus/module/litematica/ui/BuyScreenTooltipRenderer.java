package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import static me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.MaterialRow;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.RowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingMaterialSummary;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.TreeDisplayEntry;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.VisibleSlot;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 投影商店补购页面的工具栏与列表行悬浮提示渲染器。
 */
final class BuyScreenTooltipRenderer {
    private BuyScreenTooltipRenderer() {}

    record TooltipState(
            boolean onlyMissingMaterials,
            List<MissingMaterialSummary> allMissingSummaries,
            int selectedSlotsNeeded,
            int selectedBoxesNeeded,
            int allBoxesNeeded,
            int emptyShulkerCount,
            int shulkerBoxDeficit,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan,
            int scannedChestContainerCount,
            int totalExcludedFromChests,
            boolean hasExportable,
            int unpricedProbeCount,
            int totalProbeCount,
            boolean jeiAvailable) {}

    static void paintTooltip(
            VDrawContext ctx,
            int mouseX,
            int mouseY,
            int relX,
            int relY,
            TooltipState state,
            List<VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>>> visible) {
        if (SlateUi.inside(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            ctx.drawTooltip(
                    LitematicaMaterialListUi.buildMissingToggleTooltip(
                            "§f仅显示不可购买的上游缺失材料",
                            state.onlyMissingMaterials(),
                            "§7开启后汇总展示所有合成树中不可购买的上游原料及无配方缺失材料总和。",
                            "§a当前没有不可购买的上游缺失材料",
                            state.allMissingSummaries()),
                    Optional.empty(),
                    mouseX,
                    mouseY);
            return;
        }
        if (SlateUi.inside(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            paintShulkerTooltip(ctx, mouseX, mouseY, state);
            return;
        }
        if (SlateUi.inside(relX, relY, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f扫箱排除（断点续购）"));
            lines.add(Component.literal("§7静默读取周围 6 格内的箱子、大箱子、木桶与地上潜影盒"));
            lines.add(Component.literal("§7（同时统计箱子内部潜影盒所装材料），并从当前待买数量中排除。"));
            if (state.scannedChestContainerCount() > 0) {
                lines.add(Component.literal(
                        "§a本次已扫描 §f"
                                + state.scannedChestContainerCount()
                                + " §a个容器，已排除 §e"
                                + state.totalExcludedFromChests()
                                + " §a个已有材料（点击可重新扫描）"));
            } else {
                lines.add(Component.literal("§e若中途中断购买，点击此按钮即可跳过已存进周围箱子的材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (SlateUi.inside(relX, relY, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H)) {
            ctx.drawTooltip(
                    LitematicaMaterialListUi.buildExportTooltip(
                            "§f导出不可补全材料（Markdown 表格）",
                            state.hasExportable(),
                            "§7将当前所有「商店无售且不可合成」的缺失材料导出为 Markdown 表格，",
                            "§7同时复制到剪贴板并保存至 §fconfig/slimefunhelper-plus/shophelper/exports/",
                            "§a当前没有商店无售/不可合成的缺失材料"),
                    Optional.empty(),
                    mouseX,
                    mouseY);
            return;
        }
        if (SlateUi.inside(relX, relY, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f一键静默查价"));
            lines.add(Component.literal("§7自动按页依次点开对应商店交易窗口抓取买价，完成后返回本界面。"));
            if (state.unpricedProbeCount() > 0) {
                lines.add(Component.literal(
                        "§e当前有 §f" + state.unpricedProbeCount() + " §e项直售/合原料尚未记录价格，点击立即批量查价"));
            } else if (state.totalProbeCount() > 0) {
                lines.add(Component.literal(
                        "§a当前可购/合原料均已有价格；点击可重新刷新全部（共 " + state.totalProbeCount() + " 项）"));
            } else {
                lines.add(Component.literal("§7当前筛选列表暂无可查价的商店材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (!SlateUi.inside(relX, relY, LIST_X, LIST_Y, LIST_W - 8, LIST_H)) {
            return;
        }
        for (VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> slot : visible) {
            int rowRelY = slot.relY();
            TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode> entry = slot.entry();
            if (entry.isMissingSummary()) {
                if (!SlateUi.inside(relX, relY, LIST_X, rowRelY, LIST_W - 8, slot.height() - 1)) {
                    continue;
                }
                MissingMaterialSummary summary = entry.missingSummary();
                if (summary != null) {
                    ctx.drawTooltip(
                            LitematicaMaterialListUi.buildMissingSummaryTooltip(summary, "§c不可购买上游材料"),
                            Optional.empty(),
                            mouseX,
                            mouseY);
                    return;
                }
                continue;
            }
            if (entry.isTreeNode()) {
                if (!SlateUi.inside(relX, relY, LIST_X + 18, rowRelY, LIST_W - 26, slot.height() - 1)) {
                    continue;
                }
                ShopRecipePlanner.PlanNode node = entry.treeNode();
                MaterialRow owner = entry.row();
                if (node != null && owner != null) {
                    ctx.drawTooltip(buildTreeNodeTooltip(node, owner), Optional.empty(), mouseX, mouseY);
                    return;
                }
                continue;
            }
            if (!SlateUi.inside(relX, relY, LIST_X, rowRelY, 226, slot.height() - 1)) {
                continue;
            }
            MaterialRow row = entry.row();
            if (row != null) {
                ctx.drawTooltip(buildMaterialRowTooltip(row, state.jeiAvailable()), Optional.empty(), mouseX, mouseY);
                return;
            }
        }
    }

    private static void paintShulkerTooltip(VDrawContext ctx, int mouseX, int mouseY, TooltipState state) {
        boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("§f空潜影盒暂存（全局设置: " + (shulkerOn ? "§a开启" : "§7关闭") + "§f）"));
        lines.add(Component.literal("§7开启后购买/合成途中背包将满时，自动放置§b空潜影盒§7存入并继续。"));
        lines.add(Component.literal(
                "§e当前勾选估算: §f"
                        + state.selectedSlotsNeeded()
                        + " 格 §7→ 约需 §b"
                        + state.selectedBoxesNeeded()
                        + " 个§7潜影盒（全蓝图共约 "
                        + state.allBoxesNeeded()
                        + " 个）"));
        if (state.shulkerBoxDeficit() > 0) {
            lines.add(Component.literal(
                    "§a背包空潜影盒: §f"
                            + state.emptyShulkerCount()
                            + " 个 §7| §e还差 §f"
                            + state.shulkerBoxDeficit()
                            + " 个§e才能装全"));
            ShopRecipePlanner.CraftPlan prep = state.shulkerPrepPlan();
            if (prep != null) {
                String costTag = prep.rawNeeds().isEmpty()
                        ? "全复用库存 $0"
                        : "购料 $" + ShopItemMatcher.formatPrice(prep.knownCost())
                                + (prep.hasUnknownPrice() ? "+" : "");
                lines.add(Component.literal(
                        "§b可自动用箱子+潜影壳合成: §f"
                                + prep.expectedProduced()
                                + "/"
                                + state.shulkerBoxDeficit()
                                + " 个 §7("
                                + prep.summaryText()
                                + " · "
                                + costTag
                                + ")"));
                if (shulkerOn) {
                    lines.add(Component.literal("§a点击「开始购买」时会先补齐箱子/潜影壳并按需现场合盒暂存"));
                }
            } else {
                lines.add(Component.literal("§c背包与商店中均缺少足够的箱子/潜影壳，无法自动补合空盒"));
            }
        } else {
            lines.add(Component.literal("§a背包空潜影盒: §f" + state.emptyShulkerCount() + " 个（已足够装下当前勾选项）"));
        }
        ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
    }

    private static List<Component> buildTreeNodeTooltip(ShopRecipePlanner.PlanNode node, MaterialRow owner) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("§f" + BuyPlanLoader.nodeLabel(node) + " §7×" + node.requiredCount()));
        lines.add(Component.literal("§7ID: " + node.cacheKey()));
        lines.add(Component.literal("§7所属成品: §f" + owner.displayName));
        if (node.reusedLooseCount() > 0) {
            lines.add(Component.literal("§a背包直接复用: §f" + node.reusedLooseCount() + " 个"));
        }
        if (node.reusedShulkerCount() > 0) {
            lines.add(Component.literal("§a潜影盒自动取出: §f" + node.reusedShulkerCount() + " 个"));
        }
        int remAcq = Math.max(0, node.requiredCount() - node.reusedTotal());
        if (remAcq == 0 && node.reusedTotal() > 0) {
            lines.add(Component.literal("§a本项材料已全部从背包/潜影盒复用，无需购买"));
        } else if (node.unavailable()) {
            if (node.children().isEmpty()) {
                lines.add(Component.literal("§c商店中不存在（不可购买）· 仍缺 " + remAcq + " 个"));
                lines.add(Component.literal("§7需手动获取该上游材料后，才可合成 §f" + owner.displayName));
            } else {
                lines.add(Component.literal("§e中间合成产物（下游含不可购原料）：§f预计产出 " + node.producedCount() + " 个"));
                if (node.knownCost() > 0.0D || !node.hasUnknownPrice()) {
                    lines.add(Component.literal(
                            "§6其中可购原料合计: §a$"
                                    + ShopItemMatcher.formatPrice(node.knownCost())
                                    + (node.hasUnknownPrice() ? "+" : "")));
                }
            }
        } else if (node.fromShop() && node.cached() != null) {
            lines.add(Component.literal(
                    "§b商店直购: §f" + node.cached().shopTitle + " (#" + node.cached().slotIndex + ") · 需购 " + remAcq + " 个"));
            if (node.cached().buyPrice >= 0.0D) {
                lines.add(Component.literal(
                        "§6单价: §f$"
                                + ShopItemMatcher.formatPrice(node.cached().buyPrice)
                                + " §7| 小计: §a$"
                                + ShopItemMatcher.formatPrice(node.knownCost())));
            } else {
                lines.add(Component.literal("§7买价未记录"));
            }
        } else {
            lines.add(Component.literal("§b中间合成产物：§f预计产出 " + node.producedCount() + " 个（拆解原料见下级缩进）"));
            if (node.knownCost() > 0.0D || !node.hasUnknownPrice()) {
                lines.add(Component.literal(
                        "§6下级原料合计: §a$"
                                + ShopItemMatcher.formatPrice(node.knownCost())
                                + (node.hasUnknownPrice() ? "+" : "")));
            }
        }
        return lines;
    }

    private static List<Component> buildMaterialRowTooltip(MaterialRow row, boolean jeiAvailable) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("§f" + row.displayName));
        lines.add(Component.literal("§7ID: " + row.cacheKey));
        lines.add(Component.literal("§e投影缺口: §f" + row.shortage + " §7| §a背包已有: §f" + row.available));
        if (row.chestExcludedAmount > 0) {
            lines.add(Component.literal(
                    "§a周围箱子已排除: §f" + row.chestExcludedAmount + " §7| 仍需补购: §f" + row.buyAmount));
        }
        ShopRecipePlanner.CraftPlan plan = row.craftPlan();
        if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
            lines.add(Component.literal("§b商店位置: " + row.cached.shopTitle + " (#" + row.cached.slotIndex + ")"));
            if (row.shulkerReuseAmount > 0) {
                lines.add(Component.literal(
                        "§a潜影盒自动取出: §f" + row.shulkerReuseAmount + " §7| 仍需购买: §f" + row.netDirectBuyAmount()));
            }
            if (row.netDirectBuyAmount() <= 0) {
                lines.add(Component.literal("§a本项可全部从潜影盒取出，预计花费: §f$0"));
            } else if (row.cached.buyPrice >= 0.0D) {
                lines.add(Component.literal(
                        "§6单价: §f$" + ShopItemMatcher.formatPrice(row.cached.buyPrice)
                                + " §7| 本行预计: §a$"
                                + ShopItemMatcher.formatPrice(row.cached.buyPrice * row.netDirectBuyAmount())));
            } else {
                lines.add(Component.literal("§7买价未记录"));
            }
        } else if (row.kind == RowKind.CRAFT_FROM_RAW && plan != null) {
            lines.add(Component.literal(
                    "§b来源: §f优先复用背包/潜影盒材料，不足部分购料自动合成（预计产出 " + plan.expectedProduced() + " 个）"));
            appendReuseLines(lines, "§a  复用: §f", plan.reuseNeeds());
            appendBuyNeedLines(lines, "§7  购买: §f", plan.rawNeeds());
            if (row.has3x3CraftStep()) {
                lines.add(Component.literal("§e含 3×3 工作台配方：合成时需附近或背包内有工作台"));
            }
        } else if (row.kind == RowKind.CRAFT_FROM_RAW) {
            lines.add(Component.literal("§e当前所需库存复用材料已被上方勾选项占用"));
        } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
            lines.add(Component.literal("§e商店未直售，可按合成树拆解（因含不可购上游材料暂不支持一键补全）"));
            appendReuseLines(lines, "§a  可复用: §f", row.partialTree.reuseNeeds());
            appendBuyNeedLines(lines, "§a  可购买: §f", row.partialTree.buyableNeeds());
            for (ShopRecipePlanner.MissingNeed miss : row.partialTree.missingNeeds()) {
                lines.add(Component.literal(
                        "§c  不可购: §f" + ShopItemMatcher.displayLabel(miss.sample()) + " ×" + miss.count()));
            }
        } else {
            lines.add(Component.literal("§c商店中不存在"));
            lines.add(Component.literal("§7当前服务器商店缓存及可用合成配方中均无法补全该物品"));
            if (!jeiAvailable) {
                lines.add(Component.literal("§e提示: 当前未检测到 JEI 运行时，仅参考客户端已解锁配方"));
            }
        }
        return lines;
    }

    private static void appendReuseLines(
            List<Component> lines, String prefix, List<ShopRecipePlanner.ReuseNeed> reuseNeeds) {
        for (ShopRecipePlanner.ReuseNeed reuse : reuseNeeds) {
            lines.add(Component.literal(
                    prefix
                            + ShopItemMatcher.displayLabel(reuse.sample())
                            + " ×"
                            + reuse.total()
                            + " §7(背包"
                            + reuse.looseCount()
                            + " / 潜影盒"
                            + reuse.shulkerCount()
                            + ")"));
        }
    }

    private static void appendBuyNeedLines(
            List<Component> lines, String prefix, List<ShopRecipePlanner.RawNeed> rawNeeds) {
        for (ShopRecipePlanner.RawNeed need : rawNeeds) {
            String rnName = need.cached().displayName != null && !need.cached().displayName.isBlank()
                    ? need.cached().displayName
                    : ShopItemMatcher.displayLabel(need.sample());
            String pricePart = need.cached().buyPrice >= 0.0D
                    ? " §a($" + ShopItemMatcher.formatPrice(need.cached().buyPrice * need.count()) + ")"
                    : " §7(待查价)";
            lines.add(Component.literal(prefix + rnName + " ×" + need.count() + pricePart));
        }
    }
}
