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
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.Debug;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.MarkdownExportUtils;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;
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
        Minecraft mc = Minecraft.getInstance();
        if (parentScreen != null) {
            ClientUtils.setScreen(mc, parentScreen);
            return;
        }
        if (materialList != null) {
            ClientUtils.setScreen(mc, new GuiMaterialList(materialList));
            return;
        }
        ClientUtils.setScreen(mc, null);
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
}
