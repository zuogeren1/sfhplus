package me.zuogeren.slimefunhelperplus.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import me.matl114.utils.Debug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

/**
 * 材料清单的 Markdown 表格导出与组数换算工具，供投影自动收集与商店补全界面共用。
 */
public final class MarkdownExportUtils {
    private static final DateTimeFormatter FILE_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private MarkdownExportUtils() {}

    public static String escapeCell(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }

    public static String formatStackSummary(int count, int maxStack) {
        if (count <= 0) {
            return "0 个";
        }
        if (maxStack <= 1) {
            return count + " 个";
        }
        int stacks = count / maxStack;
        int rem = count % maxStack;
        if (stacks <= 0) {
            return rem + " 个";
        }
        if (rem == 0) {
            return stacks + " 组";
        }
        return stacks + " 组 + " + rem + " 个";
    }

    public static void writeExport(
            String markdown,
            @Nullable String title,
            String defaultBaseName,
            String suffix,
            String configSubdir,
            String chatPrefix,
            LocalDateTime now,
            int kindCount,
            long totalQty,
            String unitLabel) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.keyboardHandler != null) {
            mc.keyboardHandler.setClipboard(markdown);
        }
        String baseName = ServerKeyUtils.sanitizeKey(
                title == null || title.isBlank() ? defaultBaseName : title);
        String fileName = baseName + suffix + now.format(FILE_TIME_FMT) + ".md";
        Path exportDir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve(configSubdir)
                .resolve("exports");
        try {
            Files.createDirectories(exportDir);
            Path outFile = exportDir.resolve(fileName);
            Files.writeString(outFile, markdown, StandardCharsets.UTF_8);
            Debug.chat(
                    "§a["
                            + chatPrefix
                            + "] 已导出 §f"
                            + kindCount
                            + " §a"
                            + unitLabel
                            + "（共 §e"
                            + totalQty
                            + " §a个）到剪贴板与 §b"
                            + outFile.toAbsolutePath());
        } catch (IOException e) {
            Debug.info("[" + chatPrefix + "] 导出 Markdown 文件失败（已复制到剪贴板）: " + e.getMessage());
            Debug.chat(
                    "§a["
                            + chatPrefix
                            + "] 已将 §f"
                            + kindCount
                            + " §a"
                            + unitLabel
                            + "复制到剪贴板（写入文件失败: "
                            + e.getMessage()
                            + "）");
        }
    }
}
