package me.zuogeren.slimefunhelperplus.module.custommodel.audio;

import java.util.HashMap;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;

/**
 * 模型实例的音效游标表：{@code (layer, clipName) -> ModelSoundCursor}。
 * 与 {@code ModelRuntime} 的 timeline 游标同键（同片段可在不同层以独立时间轴播放），
 * 由 {@code ModelRuntime} 与 {@code runTimeline} 同步推进以保证音画对齐。
 */
public final class ModelSoundCursorTable {

    private final ModelSound sound;

    private final Map<CursorKey, ModelSoundCursor> cursors = new HashMap<>();

    private final ModelSoundCursor.SoundSink sink;

    public ModelSoundCursorTable(ModelSound sound) {
        this.sound = sound;
        this.sink = sound == null ? null : effectName -> sound.play(effectName, 1.0F);
    }

    /** {@code sound == null} 时返回 null；无自带 ogg 的模型仍需建表以触发 {@code minecraft:} 原版事件。 */
    public static ModelSoundCursorTable build(ModelSound sound) {
        return sound == null ? null : new ModelSoundCursorTable(sound);
    }

    public ModelSound sound() {
        return sound;
    }

    /** 推进 {@code layer} 上 {@code clip} 的音效到 {@code time}（须与 {@code ModelRuntime#runTimeline} 同时间基准）。 */
    public void advance(String layer, RawYsmModel.RawAnimation clip, float time) {
        if (sound == null || !sound.isActive() || clip == null) {
            return;
        }
        if (clip.soundEffects == null || clip.soundEffects.isEmpty()) {
            return;
        }
        ModelSoundCursor cursor = cursors.computeIfAbsent(new CursorKey(layer, clipName(clip)),
                key -> new ModelSoundCursor(clip.soundEffects));
        cursor.advance(time, sink);
    }

    /** 模型卸载：停掉还在解码的播放并释放字节引用。 */
    public void release() {
        cursors.clear();
        if (sound != null) {
            sound.release();
        }
    }

    private static String clipName(RawYsmModel.RawAnimation clip) {
        return clip == null || clip.name == null ? "none" : clip.name;
    }

    /** 时间轴游标的键：层标识 + 片段名。 */
    private record CursorKey(String layer, String clip) {}
}
