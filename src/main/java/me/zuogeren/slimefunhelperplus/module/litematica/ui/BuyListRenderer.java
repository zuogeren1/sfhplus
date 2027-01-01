package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import static me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen.*;

import java.util.List;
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
import org.jetbrains.annotations.Nullable;

/**
 * 投影商店补购页面的树形材料列表与底栏汇总渲染器。
 */
final class BuyListRenderer {
    private BuyListRenderer() {}

    record ListState(
            boolean onlyMissingMaterials,
            boolean allMissingEmpty,
            boolean filteredEmpty,
            int totalCachedCount,
            int directCount,
            int craftableCount,
            int unavailableCount,
            int scrollOffset,
            int totalDisplayHeight) {}

    record FooterState(
            boolean onlyMissingMaterials,
            List<MaterialRow> allRows,
            List<MissingMaterialSummary> filteredMissingSummaries,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan,
            boolean hasExportable) {}

    static void paintList(
            VDrawContext ctx,
            int px,
            int py,
            int relX,
            int relY,
            ListState state,
            List<VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>>> visible) {
        SlateUi.card(ctx, px + LIST_X, py + LIST_Y, LIST_W, LIST_H);
        if (state.filteredEmpty()) {
            String msg;
            if (state.onlyMissingMaterials()) {
                msg = state.allMissingEmpty()
                        ? "当前没有不可购买的上游缺失材料"
                        : "没有符合筛选条件的不可购买上游材料";
            } else if (state.totalCachedCount() == 0
                    && state.directCount() == 0
                    && state.craftableCount() == 0
                    && state.unavailableCount() == 0) {
                msg = "当前投影已无缺失材料";
            } else if (state.totalCachedCount() == 0) {
                msg = "当前服务器商店缓存为空，请先点击右上角「扫描商店」或手动浏览 /shop";
            } else {
                msg = "没有符合筛选条件的缺失材料";
            }
            LitematicaMaterialListUi.paintEmptyListMessage(ctx, msg, LIST_X, LIST_Y, LIST_W, LIST_H, px, py);
            return;
        }

        boolean inList = SlateUi.inside(relX, relY, LIST_X, LIST_Y, LIST_W - 8, LIST_H);
        ctx.enableScissor(px + LIST_X + 1, py + LIST_Y + 1, px + LIST_X + LIST_W - 1, py + LIST_Y + LIST_H - 1);
        try {
            for (VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> slot : visible) {
                TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode> entry = slot.entry();
                if (entry.isMissingSummary()) {
                    MissingMaterialSummary summary = entry.missingSummary();
                    if (summary == null) {
                        continue;
                    }
                    boolean hover = inList && SlateUi.inside(relX, relY, LIST_X, slot.relY(), LIST_W - 8, ROW_H - 1);
                    LitematicaMaterialListUi.paintMissingSummaryRow(
                            ctx,
                            px + LIST_X,
                            py + slot.relY(),
                            LIST_W,
                            ROW_H,
                            hover,
                            summary,
                            "不可购买",
                            "投影直接缺失 · 商店中不存在");
                    continue;
                }
                if (entry.isTreeNode()) {
                    paintTreeNodeRow(ctx, px, py, relX, relY, inList, slot);
                    continue;
                }
                paintMaterialRow(ctx, px, py, relX, relY, inList, slot);
            }
        } finally {
            ctx.disableScissor();
        }

        if (!visible.isEmpty()) {
            SlateUi.scrollbar(
                    ctx,
                    px + LIST_X + LIST_W - 5,
                    py + LIST_Y + 4,
                    LIST_H - 8,
                    state.scrollOffset(),
                    state.totalDisplayHeight(),
                    LIST_H);
        }
    }

    private static void paintMaterialRow(
            VDrawContext ctx,
            int px,
            int py,
            int relX,
            int relY,
            boolean inList,
            VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> slot) {
        MaterialRow row = slot.entry().row();
        if (row == null) {
            return;
        }
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        int rowRelY = slot.relY();
        boolean rowHover = inList && SlateUi.inside(relX, relY, LIST_X, rowRelY, LIST_W - 8, ROW_H - 1);
        SlateUi.rowBg(
                ctx,
                rx + 2,
                ry + 1,
                LIST_W - 12,
                ROW_H - 2,
                row.kind != RowKind.UNAVAILABLE && row.selected,
                rowHover,
                slot.index() % 2 == 1);

        int cx = rx + CHECK_REL_X;
        int cy = ry + (ROW_H - CHECK_SIZE) / 2;
        SlateUi.checkbox(ctx, cx, cy, CHECK_SIZE, row.kind != RowKind.UNAVAILABLE, row.selected);

        ctx.drawItem(row.sample, rx + 24, ry + 6, 0, 0);
        boolean hasTree = row.hasTree();
        int textMaxW = (row.kind == RowKind.UNAVAILABLE && !hasTree) ? 270 : (hasTree ? 178 : 198);
        int titleColor = row.kind == RowKind.UNAVAILABLE
                ? (hasTree ? 0xFFC8B4AE : SlateUi.INK_DIM)
                : (row.selected ? SlateUi.INK : SlateUi.INK2);
        SlateUi.marqueeText(ctx, row.displayName, rx + 44, ry + 4, textMaxW, titleColor);

        paintRowSubtitle(ctx, row, hasTree, rx + 44, ry + 16, textMaxW);

        if (row.kind == RowKind.UNAVAILABLE) {
            paintUnavailableRight(ctx, rx, ry, rowRelY, relX, relY, row, hasTree);
            return;
        }

        if (hasTree) {
            SlateUi.button(
                    ctx,
                    rx + EXPAND_REL_X,
                    ry + 6,
                    EXPAND_BTN_W,
                    16,
                    row.treeExpanded ? "▾" : "▸",
                    row.treeExpanded ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY,
                    SlateUi.inside(relX, relY, LIST_X + EXPAND_REL_X, rowRelY + 6, EXPAND_BTN_W, 16),
                    true);
        }
        SlateUi.button(
                ctx, rx + MINUS_REL_X, ry + 6, STEP_BTN_W, 16, "-", SlateUi.Tone.SECONDARY,
                SlateUi.inside(relX, relY, LIST_X + MINUS_REL_X, rowRelY + 6, STEP_BTN_W, 16), true);
        SlateUi.insetBox(ctx, rx + QTY_BOX_REL_X, ry + 6, QTY_BOX_W, 16, SlateUi.BORDER);
        SlateUi.button(
                ctx, rx + PLUS_REL_X, ry + 6, STEP_BTN_W, 16, "+", SlateUi.Tone.SECONDARY,
                SlateUi.inside(relX, relY, LIST_X + PLUS_REL_X, rowRelY + 6, STEP_BTN_W, 16), true);
        SlateUi.button(
                ctx, rx + PLUS64_REL_X, ry + 6, STEP64_BTN_W, 16, "+64", SlateUi.Tone.SECONDARY,
                SlateUi.inside(relX, relY, LIST_X + PLUS64_REL_X, rowRelY + 6, STEP64_BTN_W, 16), true);

        paintActionablePriceRight(ctx, rx, ry, row);
    }

    private static void paintRowSubtitle(
            VDrawContext ctx, MaterialRow row, boolean hasTree, int x, int y, int maxW) {
        String sub;
        int subColor = SlateUi.INK2;
        String chestSuffix = row.chestExcludedAmount > 0 ? " · 箱有" + row.chestExcludedAmount : "";
        ShopRecipePlanner.CraftPlan plan = row.craftPlan();
        if (row.buyAmount <= 0 && row.chestExcludedAmount > 0) {
            sub = "缺 " + row.shortage + " · 周围箱子已备齐 ×" + row.chestExcludedAmount;
            subColor = SlateUi.OK;
        } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
            int buyKinds = row.partialTree.buyableNeeds().size();
            int reuseKinds = row.partialTree.reuseNeeds().size();
            int missKinds = row.partialTree.missingNeeds().size();
            if (buyKinds > 0 && reuseKinds > 0) {
                sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "+可购" + buyKinds + " · 缺" + missKinds + "不可购";
            } else if (buyKinds > 0) {
                sub = "缺 " + row.shortage + " · 可购" + buyKinds + "种 · 缺" + missKinds + "种不可购";
            } else if (reuseKinds > 0) {
                sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "种 · 缺" + missKinds + "种不可购";
            } else {
                sub = "缺 " + row.shortage + " · 含" + missKinds + "种不可购原料";
            }
            subColor = SlateUi.WARN;
        } else if (row.kind == RowKind.CRAFT_FROM_RAW && hasTree && plan != null) {
            int rawKinds = plan.rawNeeds().size();
            int reuseKinds = plan.reuseNeeds().size();
            if (rawKinds == 0 && reuseKinds > 0) {
                sub = "缺 " + row.shortage + " · 复用 " + reuseKinds + " 种库存材料" + chestSuffix;
                subColor = SlateUi.OK;
            } else if (reuseKinds > 0) {
                sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "+买" + rawKinds + "种" + chestSuffix;
                subColor = SlateUi.ACCENT;
            } else {
                sub = "缺 " + row.shortage + " · 原料 " + rawKinds + " 种" + chestSuffix;
                subColor = SlateUi.ACCENT;
            }
        } else if (row.kind == RowKind.CRAFT_FROM_RAW && plan == null) {
            sub = "库存复用材料已被上方勾选项占用" + chestSuffix;
            subColor = SlateUi.WARN;
        } else if (row.kind == RowKind.CRAFT_FROM_RAW) {
            sub = "缺 " + row.shortage + " · 潜影盒取出 " + plan.expectedProduced() + " 个" + chestSuffix;
            subColor = SlateUi.OK;
        } else if (row.kind == RowKind.DIRECT_SHOP && row.shulkerReuseAmount > 0) {
            int netBuy = row.netDirectBuyAmount();
            sub = netBuy == 0
                    ? "缺 " + row.shortage + " · 潜影盒已有 ×" + row.shulkerReuseAmount + chestSuffix
                    : "缺 " + row.shortage + " · 取盒" + row.shulkerReuseAmount + "+买" + netBuy + chestSuffix;
            subColor = netBuy == 0 ? SlateUi.OK : SlateUi.ACCENT;
        } else if (row.chestExcludedAmount > 0) {
            sub = "缺 " + row.shortage + " 个 · 箱有" + row.chestExcludedAmount + " 仍需买" + row.buyAmount;
            subColor = SlateUi.ACCENT;
        } else {
            sub = "缺 " + row.shortage + " 个 · 已有 " + row.available + " 个";
        }
        SlateUi.marqueeText(ctx, sub, x, y, maxW, subColor);
    }

    private static void paintUnavailableRight(
            VDrawContext ctx,
            int rx,
            int ry,
            int rowRelY,
            int relX,
            int relY,
            MaterialRow row,
            boolean hasTree) {
        if (hasTree && row.partialTree != null) {
            SlateUi.button(
                    ctx,
                    rx + EXPAND_REL_X,
                    ry + 6,
                    EXPAND_BTN_W,
                    16,
                    row.treeExpanded ? "▾" : "▸",
                    row.treeExpanded ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY,
                    SlateUi.inside(relX, relY, LIST_X + EXPAND_REL_X, rowRelY + 6, EXPAND_BTN_W, 16),
                    true);
            SlateUi.textRight(ctx, "可合成 · 缺上游", rx + LIST_W - 14, ry + 4, SlateUi.WARN);
            boolean hasBuy = !row.partialTree.buyableNeeds().isEmpty();
            String bottomTag;
            int bottomColor;
            if (hasBuy) {
                if (row.partialTree.knownCost() > 0.0D || !row.partialTree.hasUnknownPrice()) {
                    bottomTag = "可购 $"
                            + ShopItemMatcher.formatPrice(row.partialTree.knownCost())
                            + (row.partialTree.hasUnknownPrice() ? "+" : "");
                    bottomColor = SlateUi.OK;
                } else {
                    bottomTag = "可购原料待查价";
                    bottomColor = SlateUi.INK2;
                }
            } else if (!row.partialTree.reuseNeeds().isEmpty()) {
                bottomTag = "含库存复用";
                bottomColor = SlateUi.OK;
            } else {
                bottomTag = "原料均无售";
                bottomColor = SlateUi.ERR;
            }
            SlateUi.textRight(ctx, bottomTag, rx + LIST_W - 14, ry + 16, bottomColor);
            return;
        }
        SlateUi.textRight(ctx, "商店中不存在", rx + LIST_W - 16, ry + 10, SlateUi.ERR);
    }

    private static void paintActionablePriceRight(VDrawContext ctx, int rx, int ry, MaterialRow row) {
        ShopRecipePlanner.CraftPlan plan = row.craftPlan();
        if (row.buyAmount <= 0 && row.chestExcludedAmount > 0) {
            SlateUi.textRight(ctx, "箱内已备齐", rx + LIST_W - 14, ry + 4, SlateUi.OK);
            SlateUi.textRight(ctx, "$0", rx + LIST_W - 14, ry + 16, SlateUi.OK);
        } else if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
            int netBuy = row.netDirectBuyAmount();
            if (netBuy == 0) {
                SlateUi.textRight(ctx, "取潜影盒", rx + LIST_W - 14, ry + 4, SlateUi.OK);
                SlateUi.textRight(ctx, "$0", rx + LIST_W - 14, ry + 16, SlateUi.OK);
            } else if (row.cached.buyPrice >= 0.0D) {
                SlateUi.textRight(
                        ctx, "$" + ShopItemMatcher.formatPrice(row.cached.buyPrice) + "/个",
                        rx + LIST_W - 14, ry + 4, SlateUi.WARN);
                SlateUi.textRight(
                        ctx, "$" + ShopItemMatcher.formatPrice(row.cached.buyPrice * netBuy),
                        rx + LIST_W - 14, ry + 16, SlateUi.OK);
            } else {
                SlateUi.textRight(ctx, "待查价", rx + LIST_W - 14, ry + 10, SlateUi.INK2);
            }
        } else if (row.kind == RowKind.CRAFT_FROM_RAW && plan != null) {
            boolean hasBuy = !plan.rawNeeds().isEmpty();
            boolean hasReuse = !plan.reuseNeeds().isEmpty();
            String tag = hasBuy
                    ? (hasReuse ? "复用+买料" : "买料合成")
                    : (plan.steps().isEmpty() ? "取潜影盒" : "复用合成");
            SlateUi.textRight(ctx, tag, rx + LIST_W - 14, ry + 4, hasBuy ? SlateUi.ACCENT : SlateUi.OK);
            String costTxt = !hasBuy
                    ? "$0"
                    : (plan.knownCost() > 0.0D || !plan.hasUnknownPrice()
                            ? "$" + ShopItemMatcher.formatPrice(plan.knownCost())
                                    + (plan.hasUnknownPrice() ? "+" : "")
                            : "原料待查价");
            SlateUi.textRight(ctx, costTxt, rx + LIST_W - 14, ry + 16, SlateUi.OK);
        } else if (row.kind == RowKind.CRAFT_FROM_RAW) {
            SlateUi.textRight(ctx, "材料已占用", rx + LIST_W - 14, ry + 10, SlateUi.WARN);
        }
    }

    private static void paintTreeNodeRow(
            VDrawContext ctx,
            int px,
            int py,
            int relX,
            int relY,
            boolean inList,
            VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> slot) {
        TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode> entry = slot.entry();
        ShopRecipePlanner.PlanNode node = entry.treeNode();
        MaterialRow owner = entry.row();
        if (node == null || owner == null) {
            return;
        }
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        boolean hover = inList && SlateUi.inside(relX, relY, LIST_X + 18, slot.relY(), LIST_W - 26, TREE_ROW_H - 1);
        boolean isUnavailableOwner = owner.kind == RowKind.UNAVAILABLE;
        boolean bright = owner.selected || isUnavailableOwner;

        int iconX = LitematicaMaterialListUi.paintTreeNodeChrome(
                ctx,
                rx,
                ry,
                LIST_W,
                TREE_ROW_H,
                TREE_INDENT,
                entry.depth(),
                entry.isLast(),
                entry.ancestorLast(),
                hover,
                isUnavailableOwner,
                owner.selected,
                node.unavailable(),
                !node.children().isEmpty());
        ctx.drawItem(node.sample(), iconX, ry + 2, 0, 0);

        int reused = node.reusedTotal();
        int remainingAcq = Math.max(0, node.requiredCount() - reused);
        String rightTag;
        int rightColor;
        if (reused > 0 && remainingAcq == 0) {
            if (node.reusedLooseCount() > 0 && node.reusedShulkerCount() > 0) {
                rightTag = "复用 · 包" + node.reusedLooseCount() + "+盒" + node.reusedShulkerCount();
            } else if (node.reusedShulkerCount() > 0) {
                rightTag = "复用 · 潜影盒×" + node.reusedShulkerCount();
            } else {
                rightTag = "复用 · 背包×" + node.reusedLooseCount();
            }
            rightColor = bright ? SlateUi.OK : SlateUi.INK2;
        } else if (node.unavailable()) {
            if (node.children().isEmpty()) {
                rightTag = reused > 0 ? "不可购买(缺" + remainingAcq + ")" : "不可购买";
                rightColor = SlateUi.ERR;
            } else {
                rightTag = "缺上游原料";
                rightColor = SlateUi.WARN;
            }
        } else if (node.fromShop()) {
            String buyPrefix = reused > 0 ? "直购×" + remainingAcq : (isUnavailableOwner ? "可购" : "直购");
            if (node.cached() != null && node.cached().buyPrice >= 0.0D) {
                rightTag = buyPrefix + " · $" + ShopItemMatcher.formatPrice(node.knownCost());
                rightColor = bright ? SlateUi.OK : SlateUi.INK2;
            } else {
                rightTag = buyPrefix + " · 待查价";
                rightColor = SlateUi.INK2;
            }
        } else {
            rightTag = reused > 0 ? "复用+合成" : "中间合成";
            rightColor = bright ? SlateUi.ACCENT : SlateUi.INK2;
        }

        int rightW = SlateUi.textWidth(rightTag);
        int textX = iconX + 20;
        int maxLabelW = Math.max(40, (rx + LIST_W - 22 - rightW) - textX);
        String namePart = BuyPlanLoader.nodeLabel(node) + " ×" + node.requiredCount();
        if (reused > 0 && remainingAcq > 0) {
            namePart += " (复用" + reused + ")";
        } else if (!node.fromShop() && !node.children().isEmpty() && node.producedCount() > node.requiredCount()) {
            namePart += " (产" + node.producedCount() + ")";
        }
        int labelColor;
        if (node.unavailable()) {
            labelColor = node.children().isEmpty() ? 0xFFFCA5A5 : 0xFFFDE68A;
        } else if (reused > 0 && remainingAcq == 0) {
            labelColor = bright ? 0xFFBBF7D0 : SlateUi.INK2;
        } else if (node.fromShop()) {
            labelColor = bright ? SlateUi.INK : SlateUi.INK2;
        } else {
            labelColor = bright ? 0xFFE0E7FF : SlateUi.INK2;
        }
        SlateUi.marqueeText(ctx, namePart, textX, ry + 6, maxLabelW, labelColor);
        SlateUi.textRight(ctx, rightTag, rx + LIST_W - 14, ry + 6, rightColor);
    }

    static void paintFooter(VDrawContext ctx, int px, int py, int relX, int relY, FooterState state) {
        SlateUi.divider(ctx, px + 1, py + FOOTER_Y - 5, PANEL_W - 2);
        int selectedDirect = 0;
        int selectedCraft = 0;
        int selectedCount = 0;
        double estCost = 0.0D;
        boolean hasUnknownPrice = false;
        for (MaterialRow row : state.allRows()) {
            if (!row.selected || row.buyAmount <= 0 || row.kind == RowKind.UNAVAILABLE) {
                continue;
            }
            selectedCount += row.buyAmount;
            if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                selectedDirect++;
                int netBuy = row.netDirectBuyAmount();
                if (netBuy > 0) {
                    if (row.cached.buyPrice >= 0.0D) {
                        estCost += row.cached.buyPrice * netBuy;
                    } else {
                        hasUnknownPrice = true;
                    }
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan() != null) {
                selectedCraft++;
                estCost += row.craftPlan().knownCost();
                if (row.craftPlan().hasUnknownPrice()) {
                    hasUnknownPrice = true;
                }
            }
        }

        boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
        int prepBoxes = 0;
        if (shulkerOn && state.shulkerPrepPlan() != null) {
            prepBoxes = state.shulkerPrepPlan().expectedProduced();
            estCost += state.shulkerPrepPlan().knownCost();
            if (state.shulkerPrepPlan().hasUnknownPrice()) {
                hasUnknownPrice = true;
            }
        }

        String stats;
        if (state.onlyMissingMaterials()) {
            long totalMissingQty = LitematicaMaterialListUi.sumMissingCounts(state.filteredMissingSummaries());
            stats = "仅看不可购上游原料: " + state.filteredMissingSummaries().size() + " 种 / 共 " + totalMissingQty + " 个";
        } else {
            stats = "直购 "
                    + selectedDirect
                    + " · 合成 "
                    + selectedCraft
                    + " ("
                    + selectedCount
                    + "个)"
                    + (prepBoxes > 0 ? " +补" + prepBoxes + "盒" : "")
                    + " · 预计: $"
                    + ShopItemMatcher.formatPrice(estCost)
                    + (hasUnknownPrice ? "+" : "");
        }
        SlateUi.text(ctx, SlateUi.ellipsis(stats, EXPORT_X - 16), px + 10, py + FOOTER_Y + 6, SlateUi.INK2);

        boolean exportHot = state.hasExportable() && SlateUi.inside(relX, relY, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H);
        SlateUi.button(ctx, px + EXPORT_X, py + FOOTER_Y, EXPORT_W, FOOTER_H,
                "导出MD", SlateUi.Tone.SECONDARY, exportHot, state.hasExportable());
        SlateUi.button(ctx, px + BACK_X, py + FOOTER_Y, BACK_W, FOOTER_H,
                "返回", SlateUi.Tone.SECONDARY, SlateUi.inside(relX, relY, BACK_X, FOOTER_Y, BACK_W, FOOTER_H), true);
        SlateUi.button(ctx, px + BUY_X, py + FOOTER_Y, BUY_W, FOOTER_H,
                "开始购买", SlateUi.Tone.PRIMARY,
                SlateUi.inside(relX, relY, BUY_X, FOOTER_Y, BUY_W, FOOTER_H),
                (selectedDirect + selectedCraft) > 0);
    }
}
