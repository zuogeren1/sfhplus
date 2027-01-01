package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.utils.Debug;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.MarkdownExportUtils;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集页与商店补全页共用的缺失材料读取、上游缺料汇总、树状连接线绘制与 Markdown 导出工具。
 */
public final class LitematicaMaterialListUi {
    private static final DateTimeFormatter EXPORT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private LitematicaMaterialListUi() {}

    public record MissingSource(String productName, int count) {}

    public record MissingMaterialSummary(
            String cacheKey,
            ItemStack sample,
            String displayName,
            int totalCount,
            List<MissingSource> sources) {}

    public record MissingItemNeed(
            ItemStack sample, String cacheKey, int targetMissing, int invAvail, int rawShortage) {}

    public record MarkdownMissingRow(String displayName, String cacheKey, int count, int maxStack) {}

    public record TreeDisplayEntry<R, N>(
            @Nullable R row,
            @Nullable N treeNode,
            @Nullable MissingMaterialSummary missingSummary,
            int depth,
            boolean isLast,
            boolean[] ancestorLast) {
        public boolean isTreeNode() {
            return treeNode != null;
        }

        public boolean isMissingSummary() {
            return missingSummary != null;
        }

        public int height(int rowH, int treeRowH) {
            return treeNode != null ? treeRowH : rowH;
        }
    }

    public record VisibleSlot<T>(int index, T entry, int relY, int height) {}

    /** 按缺失上游原料的缓存键合并各成品需求并生成按缺口降序排列的汇总列表。 */
    public static final class MissingSummaryBuilder {
        private record Acc(String key, ItemStack sample, String name, Map<String, Integer> byProduct) {
            int total() {
                int sum = 0;
                for (int c : byProduct.values()) {
                    sum += c;
                }
                return sum;
            }
        }

        private final Map<String, Acc> merged = new LinkedHashMap<>();

        public void add(String key, ItemStack sample, String displayName, String productName, int count) {
            if (count <= 0 || key == null || key.isEmpty() || sample == null || sample.isEmpty()) {
                return;
            }
            Acc acc = merged.computeIfAbsent(
                    key,
                    k -> new Acc(k, sample.copyWithCount(1), displayName, new LinkedHashMap<>()));
            acc.byProduct().merge(productName, count, Integer::sum);
        }

        public List<MissingMaterialSummary> build() {
            List<MissingMaterialSummary> out = new ArrayList<>(merged.size());
            for (Acc acc : merged.values()) {
                List<MissingSource> sources = new ArrayList<>(acc.byProduct().size());
                for (Map.Entry<String, Integer> e : acc.byProduct().entrySet()) {
                    sources.add(new MissingSource(e.getKey(), e.getValue()));
                }
                sources.sort(Comparator.comparingInt(MissingSource::count)
                        .reversed()
                        .thenComparing(MissingSource::productName));
                out.add(new MissingMaterialSummary(
                        acc.key(), acc.sample(), acc.name(), acc.total(), List.copyOf(sources)));
            }
            out.sort(Comparator.comparingInt(MissingMaterialSummary::totalCount)
                    .reversed()
                    .thenComparing(MissingMaterialSummary::displayName));
            return out;
        }
    }

    /** 从 Litematica 材料清单提取所有仍有缺口的条目（自动按清单倍率换算目标量）。 */
    public static List<MissingItemNeed> collectRawMissingNeeds(@Nullable MaterialListBase materialList) {
        if (materialList == null) {
            return List.of();
        }
        int multiplier = Math.max(1, materialList.getMultiplier());
        List<MaterialListEntry> missing = materialList.getMaterialsMissingOnly(true);
        if (missing == null || missing.isEmpty()) {
            return List.of();
        }
        List<MissingItemNeed> result = new ArrayList<>(missing.size());
        for (MaterialListEntry entry : missing) {
            if (entry == null || entry.getStack() == null || entry.getStack().isEmpty()) {
                continue;
            }
            int targetMissing = multiplier == 1
                    ? entry.getCountMissing()
                    : entry.getCountTotal() * multiplier;
            int invAvail = Math.max(0, entry.getCountAvailable());
            int rawShortage = Math.max(0, targetMissing - invAvail);
            if (rawShortage <= 0) {
                continue;
            }
            ItemStack sample = entry.getStack();
            result.add(new MissingItemNeed(
                    sample, ItemMatchUtils.toCacheKey(sample), targetMissing, invAvail, rawShortage));
        }
        return result;
    }

    public static boolean matchesMissingSummarySearch(MissingMaterialSummary summary, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim();
        String lower = needle.toLowerCase(Locale.ROOT);
        String formattedKey = ItemMatchUtils.formatCacheKeyForDisplay(summary.cacheKey());
        if (HostControls.nameMatch(summary.displayName(), needle)
                || HostControls.nameMatch(summary.cacheKey(), needle)
                || formattedKey.toLowerCase(Locale.ROOT).contains(lower)) {
            return true;
        }
        for (MissingSource src : summary.sources()) {
            if (HostControls.nameMatch(src.productName(), needle)) {
                return true;
            }
        }
        return false;
    }

    /** 绘制「仅缺失」视图下的单条上游缺失汇总行。 */
    public static void paintMissingSummaryRow(
            VDrawContext ctx,
            int rx,
            int ry,
            int listW,
            int rowH,
            boolean hover,
            MissingMaterialSummary summary,
            String rightBadge,
            String directSubText) {
        int rowBg = hover ? 0x36FB7185 : 0x20FB7185;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(rx + 2.0F, ry + 1.0F, listW - 12.0F, rowH - 2.0F, 3.0F, rowBg);
            hud.fillRoundedRect(rx + 2.0F, ry + 3.0F, 2.5F, Math.max(4.0F, rowH - 6.0F), 1.25F, SlateUi.ERR);
        }

        ctx.drawItem(summary.sample(), rx + 12, ry + 6, 0, 0);

        String topRight = "共需 " + summary.totalCount() + " 个";
        int maxStack = Math.max(1, summary.sample().getMaxStackSize());
        String stackText = MarkdownExportUtils.formatStackSummary(summary.totalCount(), maxStack);
        String bottomRight = summary.totalCount() > maxStack ? stackText + " · " + rightBadge : rightBadge;
        int rightW = Math.max(SlateUi.textWidth(topRight), SlateUi.textWidth(bottomRight));
        int textMaxW = Math.max(80, listW - 36 - 18 - rightW);

        SlateUi.marqueeText(ctx, summary.displayName(), rx + 34, ry + 4, textMaxW, SlateUi.INK);

        String sub;
        List<MissingSource> sources = summary.sources();
        if (sources.size() == 1 && sources.getFirst().productName().equals(summary.displayName())) {
            sub = directSubText;
        } else {
            StringBuilder sb = new StringBuilder("来源(").append(sources.size()).append("项): ");
            for (int i = 0; i < sources.size(); i++) {
                if (i > 0) {
                    sb.append("、");
                }
                MissingSource src = sources.get(i);
                sb.append(src.productName()).append("×").append(src.count());
            }
            sub = sb.toString();
        }
        SlateUi.marqueeText(ctx, sub, rx + 34, ry + 16, textMaxW, SlateUi.INK2);

        SlateUi.textRight(ctx, topRight, rx + listW - 14, ry + 4, SlateUi.WARN);
        SlateUi.textRight(ctx, bottomRight, rx + listW - 14, ry + 16, SlateUi.ERR);
    }

    /** 构造「仅缺失」汇总行的悬停提示明细。 */
    public static List<Component> buildMissingSummaryTooltip(
            MissingMaterialSummary summary, String headerPrefix) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("§f" + summary.displayName()));
        String idPrefix = ItemMatchUtils.isTagCacheKey(summary.cacheKey()) ? "§7标签: " : "§7ID: ";
        lines.add(Component.literal(idPrefix + ItemMatchUtils.formatCacheKeyForDisplay(summary.cacheKey())));
        int maxStack = Math.max(1, summary.sample().getMaxStackSize());
        lines.add(Component.literal(
                headerPrefix
                        + " · 总计需: §f"
                        + summary.totalCount()
                        + " 个 §7("
                        + MarkdownExportUtils.formatStackSummary(summary.totalCount(), maxStack)
                        + ")"));
        lines.add(Component.literal("§7需求来源明细:"));
        int shown = 0;
        for (MissingSource src : summary.sources()) {
            if (shown >= 10) {
                lines.add(Component.literal("§7  ... 等共 " + summary.sources().size() + " 项"));
                break;
            }
            lines.add(Component.literal("§7  - §f" + src.productName() + " §e×" + src.count()));
            shown++;
        }
        return lines;
    }

    /** 绘制合成依赖树节点的垂直祖先竖线与当前分支拐线，返回图标绘制 X 坐标。 */
    public static int paintTreeGuides(
            VDrawContext ctx,
            int treeBaseX,
            int ry,
            int rowH,
            int indent,
            int depth,
            boolean isLast,
            boolean[] ancestors,
            int lineColor) {
        int lineX = treeBaseX + Math.max(0, depth - 1) * indent + 4;
        int vertH = isLast ? (rowH / 2 + 1) : rowH;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            for (int d = 1; d < depth; d++) {
                if (d - 1 < ancestors.length && !ancestors[d - 1]) {
                    int ax = treeBaseX + (d - 1) * indent + 4;
                    hud.fillRect(ax, ry, 1.0F, rowH, lineColor);
                }
            }
            hud.fillRect(lineX, ry, 1.0F, vertH, lineColor);
            hud.fillRect(lineX, ry + rowH / 2, 8.0F, 1.0F, lineColor);
        }
        return lineX + 10;
    }

    /** 导出缺失材料清单（非汇总模式）为 Markdown 表格。 */
    public static void exportMissingListMarkdown(
            List<MarkdownMissingRow> rows,
            @Nullable MaterialListBase materialList,
            String heading,
            String serverKey,
            @Nullable String extraMetaLine,
            String defaultBaseName,
            String suffix,
            String configSubdir,
            String chatPrefix,
            String emptyHint,
            String unitLabel) {
        if (rows == null || rows.isEmpty()) {
            Debug.chat(emptyHint);
            return;
        }
        List<MarkdownMissingRow> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparingInt(MarkdownMissingRow::count)
                .reversed()
                .thenComparing(MarkdownMissingRow::displayName));
        long totalQty = 0;
        for (MarkdownMissingRow r : sorted) {
            totalQty += r.count();
        }
        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        StringBuilder md = new StringBuilder();
        md.append("# ").append(heading).append("\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        if (extraMetaLine != null && !extraMetaLine.isBlank()) {
            md.append(extraMetaLine).append('\n');
        }
        md.append("- 导出时间: ").append(now.format(EXPORT_TIME_FMT)).append('\n');
        md.append("- 总计: ").append(sorted.size()).append(" 种 / ").append(totalQty).append(" 个\n\n");
        md.append("| 序号 | 物品名称 | 物品ID | 缺失数量 | 组数换算 |\n");
        md.append("| --- | --- | --- | ---: | ---: |\n");
        for (int i = 0; i < sorted.size(); i++) {
            MarkdownMissingRow r = sorted.get(i);
            String name = MarkdownExportUtils.escapeCell(r.displayName());
            String displayId = ItemMatchUtils.formatCacheKeyForDisplay(r.cacheKey());
            String id = "-".equals(displayId) ? "-" : "`" + MarkdownExportUtils.escapeCell(displayId) + "`";
            String stacksStr = MarkdownExportUtils.formatStackSummary(r.count(), Math.max(1, r.maxStack()));
            md.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(name)
                    .append(" | ")
                    .append(id)
                    .append(" | ")
                    .append(r.count())
                    .append(" | ")
                    .append(stacksStr)
                    .append(" |\n");
        }
        MarkdownExportUtils.writeExport(
                md.toString(),
                title,
                defaultBaseName,
                suffix,
                configSubdir,
                chatPrefix,
                now,
                sorted.size(),
                totalQty,
                unitLabel);
    }

    /** 导出「仅缺失」上游原料汇总表为 Markdown 表格。 */
    public static void exportMissingSummariesMarkdown(
            List<MissingMaterialSummary> summaries,
            @Nullable MaterialListBase materialList,
            String heading,
            String serverKey,
            @Nullable String extraMetaLine,
            String defaultBaseName,
            String suffix,
            String configSubdir,
            String chatPrefix,
            String emptyHint,
            String unitLabel) {
        if (summaries == null || summaries.isEmpty()) {
            Debug.chat(emptyHint);
            return;
        }
        long totalQty = 0;
        for (MissingMaterialSummary s : summaries) {
            totalQty += s.totalCount();
        }
        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        StringBuilder md = new StringBuilder();
        md.append("# ").append(heading).append("\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        if (extraMetaLine != null && !extraMetaLine.isBlank()) {
            md.append(extraMetaLine).append('\n');
        }
        md.append("- 导出时间: ").append(now.format(EXPORT_TIME_FMT)).append('\n');
        md.append("- 总计: ").append(summaries.size()).append(" 种 / ").append(totalQty).append(" 个\n\n");
        md.append("| 序号 | 原料名称 | 物品ID | 总计需求 | 组数换算 | 用途来源 |\n");
        md.append("| --- | --- | --- | ---: | ---: | --- |\n");
        for (int i = 0; i < summaries.size(); i++) {
            MissingMaterialSummary s = summaries.get(i);
            String name = MarkdownExportUtils.escapeCell(s.displayName());
            String displayId = ItemMatchUtils.formatCacheKeyForDisplay(s.cacheKey());
            String id = "-".equals(displayId) ? "-" : "`" + MarkdownExportUtils.escapeCell(displayId) + "`";
            String stacksStr =
                    MarkdownExportUtils.formatStackSummary(s.totalCount(), Math.max(1, s.sample().getMaxStackSize()));
            StringBuilder srcBuf = new StringBuilder();
            for (int j = 0; j < s.sources().size(); j++) {
                if (j > 0) {
                    srcBuf.append("、");
                }
                MissingSource src = s.sources().get(j);
                srcBuf.append(src.productName()).append("×").append(src.count());
            }
            md.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(name)
                    .append(" | ")
                    .append(id)
                    .append(" | ")
                    .append(s.totalCount())
                    .append(" | ")
                    .append(stacksStr)
                    .append(" | ")
                    .append(MarkdownExportUtils.escapeCell(srcBuf.toString()))
                    .append(" |\n");
        }
        MarkdownExportUtils.writeExport(
                md.toString(),
                title,
                defaultBaseName,
                suffix,
                configSubdir,
                chatPrefix,
                now,
                summaries.size(),
                totalQty,
                unitLabel);
    }

    public static void closeBackToMaterialList(
            @Nullable Screen parentScreen, @Nullable MaterialListBase materialList) {
        if (parentScreen != null) {
            HostScreens.set(parentScreen);
            return;
        }
        if (materialList != null) {
            HostScreens.set(new GuiMaterialList(materialList));
            return;
        }
        HostScreens.close();
    }

    public static int parseNonNegativeInt(@Nullable String text, int fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(0, Integer.parseInt(text.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static <T> int totalDisplayHeight(List<T> entries, ToIntFunction<T> heightFn) {
        int h = 0;
        for (T entry : entries) {
            h += heightFn.applyAsInt(entry);
        }
        return h;
    }

    public static <T> int maxScrollOffset(List<T> entries, ToIntFunction<T> heightFn, int listH) {
        return Math.max(0, totalDisplayHeight(entries, heightFn) - listH);
    }

    public static <T> List<VisibleSlot<T>> computeVisibleSlots(
            List<T> entries, ToIntFunction<T> heightFn, int listY, int listH, int scrollOffset) {
        List<VisibleSlot<T>> slots = new ArrayList<>();
        int curY = listY - scrollOffset;
        for (int i = 0; i < entries.size(); i++) {
            T entry = entries.get(i);
            int h = heightFn.applyAsInt(entry);
            if (curY + h > listY && curY < listY + listH) {
                slots.add(new VisibleSlot<>(i, entry, curY, h));
            }
            curY += h;
        }
        return slots;
    }

    public static boolean handleListWheel(SmoothScroll scroll, int maxScroll, double amount) {
        if (maxScroll <= 0 || amount == 0.0D) {
            return false;
        }
        double delta = amount > 0.0D ? -36.0D : 36.0D;
        scroll.scrollBy(delta, maxScroll);
        return true;
    }

    @Nullable
    public static <T> VisibleSlot<T> hitTestSlot(
            List<VisibleSlot<T>> visible, int relX, int relY, int x, int w, int heightTrim) {
        for (VisibleSlot<T> slot : visible) {
            if (SlateUi.inside(relX, relY, x, slot.relY(), w, slot.height() - heightTrim)) {
                return slot;
            }
        }
        return null;
    }

    public static boolean[] pushAncestorLast(boolean[] ancestorLast, boolean isLast) {
        boolean[] next = new boolean[ancestorLast.length + 1];
        System.arraycopy(ancestorLast, 0, next, 0, ancestorLast.length);
        next[ancestorLast.length] = isLast;
        return next;
    }

    public static <R, N> void appendTreeNodes(
            List<TreeDisplayEntry<R, N>> out,
            R owner,
            List<N> nodes,
            Function<N, List<N>> childrenFn,
            int depth,
            boolean[] ancestorLast) {
        for (int i = 0; i < nodes.size(); i++) {
            N node = nodes.get(i);
            boolean isLast = i == nodes.size() - 1;
            out.add(new TreeDisplayEntry<>(owner, node, null, depth, isLast, ancestorLast));
            List<N> children = childrenFn.apply(node);
            if (!children.isEmpty()) {
                appendTreeNodes(out, owner, children, childrenFn, depth + 1, pushAncestorLast(ancestorLast, isLast));
            }
        }
    }

    /** 筛选完全位于列表可视区内的编辑行，返回「行键 -> 输入框绝对 Y」映射。 */
    public static <K, T> Map<K, Integer> collectVisibleQtyBoxTargets(
            List<VisibleSlot<T>> visible,
            int listY,
            int listH,
            int panelY,
            int boxYOffset,
            Function<T, @Nullable K> keyExtractor) {
        Map<K, Integer> targets = new LinkedHashMap<>();
        for (VisibleSlot<T> slot : visible) {
            K key = keyExtractor.apply(slot.entry());
            if (key == null) {
                continue;
            }
            if (slot.relY() < listY || slot.relY() + slot.height() > listY + listH) {
                continue;
            }
            targets.put(key, panelY + slot.relY() + boxYOffset);
        }
        return targets;
    }

    /** 仅更新已挂载输入框的坐标与可见性，不增删控件树，供平滑滚动逐帧跟随。 */
    public static <K> void updateMountedQtyBoxPositions(
            Map<K, EditBox> mountedBoxes, Map<K, Integer> targetBoxY) {
        for (Map.Entry<K, EditBox> e : mountedBoxes.entrySet()) {
            EditBox box = e.getValue();
            Integer nextY = targetBoxY.get(e.getKey());
            if (nextY != null) {
                if (box.getY() != nextY) {
                    box.setY(nextY);
                }
                box.setVisible(true);
                box.active = true;
            } else {
                box.setVisible(false);
                box.active = false;
                box.setFocused(false);
            }
        }
    }

    public static <K> void syncMountedQtyBoxes(
            Map<K, EditBox> mountedBoxes,
            Map<K, Integer> targetBoxY,
            Consumer<EditBox> remover,
            BiFunction<K, Integer, EditBox> creator) {
        List<K> toRemove = new ArrayList<>();
        for (K existing : mountedBoxes.keySet()) {
            if (!targetBoxY.containsKey(existing)) {
                toRemove.add(existing);
            }
        }
        for (K rem : toRemove) {
            EditBox old = mountedBoxes.remove(rem);
            if (old != null) {
                remover.accept(old);
            }
        }
        for (Map.Entry<K, Integer> e : targetBoxY.entrySet()) {
            K key = e.getKey();
            int boxY = e.getValue();
            EditBox existing = mountedBoxes.get(key);
            if (existing != null) {
                if (existing.getY() != boxY) {
                    existing.setY(boxY);
                }
                existing.setVisible(true);
                existing.active = true;
            } else {
                mountedBoxes.put(key, creator.apply(key, boxY));
            }
        }
    }

    public static long sumMissingCounts(List<MissingMaterialSummary> summaries) {
        long sum = 0;
        for (MissingMaterialSummary s : summaries) {
            sum += s.totalCount();
        }
        return sum;
    }

    public static List<Component> buildMissingToggleTooltip(
            String titlePrefix,
            boolean active,
            String descLine,
            String emptyLine,
            List<MissingMaterialSummary> summaries) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(titlePrefix + "（当前: " + (active ? "§a开启" : "§7关闭") + "§f）"));
        lines.add(Component.literal(descLine));
        if (summaries.isEmpty()) {
            lines.add(Component.literal(emptyLine));
        } else {
            lines.add(Component.literal(
                    "§e当前汇总: §f" + summaries.size() + " §e种 / 共 §f" + sumMissingCounts(summaries) + " §e个"));
            lines.add(Component.literal("§7开启状态下点击底部「导出MD」将直接导出本汇总表。"));
        }
        return lines;
    }

    public static List<Component> buildExportTooltip(
            String title, boolean hasExportable, String descLine1, String descLine2, String emptyLine) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(title));
        if (hasExportable) {
            lines.add(Component.literal(descLine1));
            lines.add(Component.literal(descLine2));
        } else {
            lines.add(Component.literal(emptyLine));
        }
        return lines;
    }

    public static void paintEmptyListMessage(
            VDrawContext ctx, String msg, int listX, int listY, int listW, int listH, int px, int py) {
        List<String> wrapped = SlateUi.wrap(msg, listW - 40);
        int ty = py + listY + Math.max(20, (listH - wrapped.size() * 12) / 2);
        for (String line : wrapped) {
            SlateUi.textCenter(ctx, line, px + listX + listW / 2, ty, SlateUi.INK2);
            ty += 12;
        }
    }

    /** 绘制合成树子行的背景色块、左侧状态色条与树状连接线，返回图标绘制 X 坐标。 */
    public static int paintTreeNodeChrome(
            VDrawContext ctx,
            int rx,
            int ry,
            int listW,
            int treeRowH,
            int treeIndent,
            int depth,
            boolean isLast,
            boolean[] ancestorLast,
            boolean hover,
            boolean isMissingOwner,
            boolean ownerSelected,
            boolean nodeBad,
            boolean hasChildren) {
        int bg;
        if (isMissingOwner) {
            bg = nodeBad
                    ? (hover ? 0x32FB7185 : 0x1CFB7185)
                    : (hover ? 0x244ADE80 : 0x144ADE80);
        } else {
            bg = ownerSelected
                    ? (hover ? 0x2A818CF8 : 0x16818CF8)
                    : (hover ? SlateUi.ROW_HOVER : 0x06FFFFFF);
        }
        int barColor;
        if (nodeBad) {
            barColor = hasChildren ? SlateUi.WARN : SlateUi.ERR;
        } else if (isMissingOwner) {
            barColor = SlateUi.OK;
        } else {
            barColor = ownerSelected ? SlateUi.ACCENT : SlateUi.INK_DIM;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(rx + 18.0F, ry, listW - 28.0F, treeRowH - 1.0F, 2.5F, bg);
            hud.fillRect(rx + 18.0F, ry + 1.0F, 2.0F, treeRowH - 3.0F, barColor);
        }
        int lineColor = isMissingOwner ? 0x55FB7185 : (ownerSelected ? 0x66818CF8 : 0x33FFFFFF);
        return paintTreeGuides(ctx, rx + 24, ry, treeRowH, treeIndent, depth, isLast, ancestorLast, lineColor);
    }
}
