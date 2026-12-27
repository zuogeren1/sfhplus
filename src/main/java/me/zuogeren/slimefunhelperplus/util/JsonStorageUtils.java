package me.zuogeren.slimefunhelperplus.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.Nullable;

/**
 * 插件侧 JSON 持久化通用工具：统一配置根目录、{@link Gson} 实例与临时文件原子落盘。
 */
public final class JsonStorageUtils {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private JsonStorageUtils() {}

    public static Path pluginConfigDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("slimefunhelper-plus");
    }

    public static Path pluginConfigPath(String... segments) {
        Path path = pluginConfigDir();
        for (String segment : segments) {
            path = path.resolve(segment);
        }
        return path;
    }

    @Nullable
    public static String readStringIfRegularFile(@Nullable Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public static void writeJsonAtomic(Path target, Object data) throws IOException {
        writeStringAtomic(target, GSON.toJson(data));
    }

    /** 先写入同目录 {@code .tmp} 再原子替换目标文件，避免崩溃或异常中断导致 JSON 半截损坏。 */
    public static void writeStringAtomic(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
            throw e;
        }
    }
}
