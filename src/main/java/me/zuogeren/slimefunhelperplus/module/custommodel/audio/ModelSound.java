package me.zuogeren.slimefunhelperplus.module.custommodel.audio;

import java.util.LinkedHashMap;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;
import net.minecraft.resources.Identifier;

/**
 * 模型自带音效表：{@code soundFiles} 直接存 Ogg Vorbis 字节（直接引用 {@link RawYsmModel} 数组不复制）。
 * 音效关键帧先查 {@code soundFiles}，未命中时仅对带命名空间冒号的 ID 按原版声音事件播放，其余静默丢弃。
 */
public final class ModelSound {

    /** 名字 → ogg 字节；空表表示这个模型没有自带音频。整体替换而不是原地清空，渲染线程可能正在查表。 */
    private volatile Map<String, byte[]> files;

    /** 模型是否还在用：{@link #release()} 之后正在跑的播放会在下一个 chunk 边界退出。 */
    private volatile boolean active = true;

    private ModelSound(Map<String, byte[]> files) {
        this.files = files;
    }

    /**
     * 从反序列化结果构建音效表；无自带 ogg 时仍返回实例以支持 {@code minecraft:} 原版事件，
     * 仅 {@code model == null} 时返回 {@code null}。
     */
    public static ModelSound build(RawYsmModel model) {
        if (model == null) {
            return null;
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        if (model.soundFiles != null) {
            for (Map.Entry<String, RawYsmModel.RawDataFile> entry : model.soundFiles.entrySet()) {
                RawYsmModel.RawDataFile file = entry.getValue();
                if (entry.getKey() == null || file == null || file.data == null || file.data.length == 0) {
                    continue;
                }
                files.put(entry.getKey(), file.data);
            }
        }
        return new ModelSound(files);
    }

    public boolean isActive() {
        return active;
    }

    /** 模型卸载时调用：让还在解码的播放尽快收尾，并释放字节引用。 */
    public void release() {
        active = false;
        files = Map.of();
    }

    public int size() {
        return files.size();
    }

    /** 播放音效关键帧；{@code volume} 为资源侧音量（当前固定 1.0），玩家音量在 {@link ModelSoundPlayer} 中相乘。 */
    public void play(String effectName, float volume) {
        if (!active || effectName == null || effectName.isEmpty()) {
            return;
        }
        byte[] ogg = files.get(effectName);
        if (ogg != null) {
            ModelSoundPlayer.get().playCustom(this, ogg, volume);
            return;
        }
        // 带冒号的才是资源 id；不带冒号的未命中名字是作者漏打包，按原版事件解析只会白打一条警告
        if (effectName.indexOf(':') < 0) {
            return;
        }
        Identifier location = Identifier.tryParse(effectName);
        if (location != null) {
            ModelSoundPlayer.get().playVanilla(location, volume);
        }
    }
}
