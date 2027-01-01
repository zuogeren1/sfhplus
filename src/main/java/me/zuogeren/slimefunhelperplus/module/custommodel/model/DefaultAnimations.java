package me.zuogeren.slimefunhelperplus.module.custommodel.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.YsmAnimationParsing;

/**
 * 内置默认模型动画表（{@code main} 与 {@code arm} JSON 合并，后者覆盖前者）。
 * 自定义模型缺失片段时由 {@code ModelRuntime#clip(String)} 回退至此；仅加载一次，资源缺失时返回空表。
 */
final class DefaultAnimations {

    private static final String ROOT = "/assets/slimefunhelperplus/custommodel/default/";
    private static final String[] FILES = {"main.animation.json", "arm.animation.json"};

    private static Map<String, RawYsmModel.RawAnimation> cache;

    private DefaultAnimations() {
    }

    static synchronized Map<String, RawYsmModel.RawAnimation> clips() {
        if (cache != null) {
            return cache;
        }
        Map<String, RawYsmModel.RawAnimation> loaded = new LinkedHashMap<>();
        int parsed = 0;
        for (String file : FILES) {
            byte[] data = read(ROOT + file);
            if (data == null) {
                continue;
            }
            try {
                RawYsmModel.RawAnimationFile animationFile = YsmAnimationParsing.parseAnimationFile(data);
                parsed++;
                for (Map.Entry<String, RawYsmModel.RawAnimation> entry : animationFile.animations.entrySet()) {
                    entry.getValue().name = entry.getKey();
                    loaded.put(entry.getKey(), entry.getValue());
                }
            } catch (RuntimeException error) {
                CustomModelModule.logDebug("[SFH+] 默认动画解析失败 " + file + ": " + error);
            }
        }
        cache = Collections.unmodifiableMap(loaded);
        CustomModelModule.logDebug("[SFH+] defaultClips=" + cache.size() + " files=" + parsed);
        return cache;
    }

    private static byte[] read(String path) {
        try (InputStream stream = DefaultAnimations.class.getResourceAsStream(path)) {
            if (stream == null) {
                CustomModelModule.logDebug("[SFH+] 默认动画资源缺失 " + path);
                return null;
            }
            return stream.readAllBytes();
        } catch (IOException error) {
            CustomModelModule.logDebug("[SFH+] 默认动画读取失败 " + path + ": " + error);
            return null;
        }
    }
}
