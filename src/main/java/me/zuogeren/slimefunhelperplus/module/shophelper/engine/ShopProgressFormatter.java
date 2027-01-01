package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import me.zuogeren.slimefunhelperplus.module.shophelper.QuickSellMode;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import org.jetbrains.annotations.Nullable;

/**
 * 静默商店任务的进度条更新与状态文本格式化器。
 */
public final class ShopProgressFormatter {
    private final ShopTaskContext ctx;

    public ShopProgressFormatter(ShopTaskContext ctx) {
        this.ctx = ctx;
    }

    public void updateProgressBar(boolean force) {
        if (ctx.mc.player == null || !ctx.isRunning()) {
            return;
        }
        ctx.progressBar.update(buildProgressMessage(), force);
    }

    public void clearProgressBar() {
        ctx.progressBar.clear();
    }

    @Nullable
    public String buildProgressMessage() {
        if (ctx.taskMode == ShopTaskContext.TaskMode.SCAN_CATALOG) {
            String curPage = formatScreenPageShort(ctx.activeScreenTitle);
            String dir = ctx.scanningBackward ? "←" : "→";
            String pagePart = curPage.isEmpty() ? "" : " §7[当前: " + curPage + " " + dir + "]";
            return "§b[ShopHelper] §f进度: 正在扫描商店目录 · 已扫 §e"
                    + ctx.scanVisitedPages.size()
                    + "§f 页"
                    + pagePart
                    + " §f· 缓存 §a"
                    + ctx.store.getCurrentProfile().catalog.size()
                    + "§f 项";
        }
        if (ctx.taskMode == ShopTaskContext.TaskMode.PROBE_PRICE) {
            ShopTaskContext.TradeTarget cur = ctx.currentTarget();
            int total = Math.max(1, ctx.tradeQueue.size());
            int idx = Math.min(ctx.currentTargetIndex + 1, total);
            String name = cur != null ? cur.label : "";
            return "§b[ShopHelper] §f查价进度: §e["
                    + idx
                    + "/"
                    + total
                    + "] §f"
                    + name
                    + " §7(已查 "
                    + ctx.tradedItemKinds
                    + " 项)"
                    + formatPageProgressSuffix(cur);
        }
        if (ctx.state == ShopTaskContext.State.EXTRACTING_PLACE
                || ctx.state == ShopTaskContext.State.EXTRACTING_PLACE_WAIT
                || ctx.state == ShopTaskContext.State.EXTRACTING_TAKE) {
            int remExtract = 0;
            for (ShopTaskContext.ExtractTarget t : ctx.extractQueue) {
                remExtract += Math.max(0, t.remainingCount);
            }
            String stage = ctx.state == ShopTaskContext.State.EXTRACTING_TAKE
                    ? "正在从潜影盒取出复用材料（待取 " + remExtract + " 个）"
                    : "正在放置/打开材料潜影盒";
            return "§b[ShopHelper] §a进度: " + stage;
        }
        if (ctx.taskMode == ShopTaskContext.TaskMode.SCAN_NEARBY_CHESTS) {
            return "§b[ShopHelper] §a正在扫描周围容器（已完成 §f"
                    + ctx.nearbyScanContainerCount
                    + "§a 个，剩余 §e"
                    + ctx.nearbyScanQueue.size()
                    + "§a 个）";
        }
        if (ctx.state == ShopTaskContext.State.PACKING_WAIT_DROP_FREE) {
            return "§b[ShopHelper] §d进度: 背包已满，正暂丢 1 组物品到脚下腾位合成空潜影盒...";
        }
        if (ctx.state == ShopTaskContext.State.PACKING_WAIT_DROPPED_PICKUP) {
            return "§b[ShopHelper] §d进度: 空潜影盒已放好，正等待捡起脚下暂丢物品后存入...";
        }
        if (ctx.state == ShopTaskContext.State.PACKING_PLACE
                || ctx.state == ShopTaskContext.State.PACKING_PLACE_WAIT
                || ctx.state == ShopTaskContext.State.PACKING_DEPOSIT
                || ctx.state == ShopTaskContext.State.PACKING_RESUME_SHOP) {
            int remBatch = 0;
            for (ShopTaskContext.TradeTarget t : ctx.tradeQueue) {
                if (t.buy && t.batchBoughtCount > 0) {
                    remBatch += t.batchBoughtCount;
                }
            }
            String stage = ctx.state == ShopTaskContext.State.PACKING_DEPOSIT
                    ? "正在存入空潜影盒（待存 " + remBatch + " 个）"
                    : (ctx.state == ShopTaskContext.State.PACKING_RESUME_SHOP
                            ? "装盒完毕，正在返回商店"
                            : "正在放置/打开空潜影盒");
            return "§b[ShopHelper] §d进度: " + stage + " §7| 累计已购 §a" + ctx.totalTradedCount + "§7 个";
        }
        if (ctx.isCollectingState()) {
            String stage = switch (ctx.state) {
                case COLLECTING_BREAK -> "正在挖起潜影盒";
                case COLLECTING_FIND_DROP -> "正在使用 Baritone 寻路捡取潜影盒";
                case COLLECTING_FIND_CHEST,
                        COLLECTING_MOVE_TO_CHEST,
                        COLLECTING_OPEN_CHEST,
                        COLLECTING_STORE_CHEST -> "正在将潜影盒存入附近箱子";
                case COLLECTING_RETURN -> "正在使用 Baritone 返回原位";
                default -> "正在回收潜影盒";
            };
            return "§b[ShopHelper] §d进度: " + stage + " §7| 已回收 §a" + ctx.totalShulkersCollected + "§7 盒";
        }
        if (ctx.state == ShopTaskContext.State.CRAFTING_PREPARE
                || ctx.state == ShopTaskContext.State.CRAFTING_TABLE_PLACE_WAIT
                || ctx.state == ShopTaskContext.State.CRAFTING_OPEN_TABLE
                || ctx.state == ShopTaskContext.State.CRAFTING_FILL
                || ctx.state == ShopTaskContext.State.CRAFTING_TAKE) {
            if (ctx.craftingShulkerOnSpot) {
                return "§b[ShopHelper] §d正在用箱子+潜影壳现场合成空潜影盒...";
            }
            int totalChunks = Math.max(1, ctx.craftChunks.size());
            int chunkIdx = Math.max(1, Math.min(ctx.activeCraftChunkIndex + 1, totalChunks));
            CraftStep step = ctx.currentCraftStep();
            String outName = step != null ? ShopItemMatcher.displayLabel(step.recipe().output()) : "合成";
            return "§b[ShopHelper] §3自动合成中: §e[批次 "
                    + chunkIdx
                    + "/"
                    + totalChunks
                    + "] §f"
                    + outName
                    + " §7(已合成 "
                    + ctx.totalCraftedOutputs
                    + " 个)";
        }

        ShopTaskContext.TradeTarget cur = ctx.currentTarget();
        int totalKinds = Math.max(1, ctx.tradeQueue.size());
        int kindIdx = Math.min(ctx.currentTargetIndex + 1, totalKinds);
        String verb = ctx.taskMode == ShopTaskContext.TaskMode.BUY ? "购买" : "出售";
        String pageSuffix = formatPageProgressSuffix(cur);
        if (cur == null) {
            return "§b[ShopHelper] §f" + verb + "进度: 已交易 §a" + ctx.totalTradedCount + "§f 个" + pageSuffix;
        }
        if (cur.fillInventory) {
            return "§b[ShopHelper] §f"
                    + verb
                    + "进度: §e["
                    + kindIdx
                    + "/"
                    + totalKinds
                    + "] §f"
                    + cur.label
                    + " §a已购 "
                    + ctx.totalTradedCount
                    + " 个 §7(买满背包)"
                    + pageSuffix;
        }
        int curDone = Math.max(0, cur.initialTarget - cur.remainingTarget);
        int grandTotal = 0;
        int grandDone = 0;
        for (ShopTaskContext.TradeTarget t : ctx.tradeQueue) {
            if (!t.fillInventory && t.initialTarget > 0) {
                grandTotal += t.initialTarget;
                grandDone += Math.max(0, t.initialTarget - t.remainingTarget);
            }
        }
        if (totalKinds > 1 && grandTotal > 0) {
            int pct = ChatProgressBar.percent(grandDone, grandTotal);
            return "§b[ShopHelper] §f"
                    + verb
                    + "进度: §e["
                    + kindIdx
                    + "/"
                    + totalKinds
                    + "] §f"
                    + cur.label
                    + " §a"
                    + curDone
                    + "/"
                    + cur.initialTarget
                    + " §7(总 "
                    + grandDone
                    + "/"
                    + grandTotal
                    + " · "
                    + pct
                    + "%)"
                    + pageSuffix;
        }
        int pct = ChatProgressBar.percent(curDone, cur.initialTarget);
        return "§b[ShopHelper] §f"
                + verb
                + "进度: §e["
                + kindIdx
                + "/"
                + totalKinds
                + "] §f"
                + cur.label
                + " §a"
                + curDone
                + "/"
                + cur.initialTarget
                + " §7("
                + pct
                + "%)"
                + pageSuffix;
    }

    private String formatPageProgressSuffix(@Nullable ShopTaskContext.TradeTarget cur) {
        if (ctx.state == ShopTaskContext.State.OPENING_ENTRY) {
            return " §7| 打开商店中...";
        }
        if (ctx.state != ShopTaskContext.State.LOCATING_ITEM) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" §7| ");
        if (ctx.pageFlipCount > 0) {
            sb.append("翻页 ")
                    .append(ctx.pageFlipCount)
                    .append("次")
                    .append(ctx.scanningBackward ? "←" : "→");
        } else {
            sb.append("定位中");
        }
        ShopServerStore.TitlePageInfo curInfo =
                ShopServerStore.parseTitlePageInfo(ctx.activeScreenTitle);
        ShopServerStore.TitlePageInfo targetInfo = (cur != null && cur.cachedHint != null)
                ? ShopServerStore.parseTitlePageInfo(cur.cachedHint.shopTitle)
                : null;
        if (curInfo != null) {
            sb.append(" · 第").append(curInfo.page()).append("页");
            if (targetInfo != null && targetInfo.page() != curInfo.page()) {
                sb.append("/目标第").append(targetInfo.page()).append("页");
            }
        } else {
            String curTitle = formatScreenPageShort(ctx.activeScreenTitle);
            if (!curTitle.isEmpty()) {
                sb.append(" · ").append(curTitle);
            }
        }
        return sb.toString();
    }

    public static String formatScreenPageShort(@Nullable String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "";
        }
        ShopServerStore.TitlePageInfo info = ShopServerStore.parseTitlePageInfo(rawTitle);
        if (info != null) {
            return "第" + info.page() + "页";
        }
        String clean = ShopItemMatcher.stripColor(rawTitle).trim();
        return clean.length() > 14 ? clean.substring(0, 14) + "..." : clean;
    }

    public static String modeLabel(QuickSellMode mode) {
        return switch (mode) {
            case CUSTOM_LIST -> "自定义名单";
            case HAND_MATCHING -> "主手同类全部";
            case MAIN_HAND -> "仅主手";
        };
    }
}
