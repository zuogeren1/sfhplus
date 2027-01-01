package me.zuogeren.slimefunhelperplus.module.custommodel.audio;

import java.util.List;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;

/**
 * 单条片段的音效游标：与 {@code ModelRuntime#runTimeline} 同构，逐帧触发游标后 {@code <= time} 的关键帧。
 * 循环回卷（{@code time} 变小）时先补发上一轮剩余条目再归零；首帧（{@code NaN}）直接从 0 开始不补发。
 * 按「层 + 片段名」由 {@link ModelSoundCursorTable} 分别维护。
 */
public final class ModelSoundCursor {

    private final List<RawYsmModel.RawSoundEffect> keyframes;

    private int next;

    private float time = Float.NaN;

    public ModelSoundCursor(List<RawYsmModel.RawSoundEffect> keyframes) {
        this.keyframes = keyframes;
    }

    public boolean isEmpty() {
        return keyframes == null || keyframes.isEmpty();
    }

    /** 推进到片段内时间 {@code time}；{@code sink} 为 null 时仅静默推进，避免模型不可见期间积压音效。 */
    public void advance(float time, SoundSink sink) {
        if (isEmpty()) {
            return;
        }
        if (Float.isNaN(this.time)) {
            // 首帧没有上一轮可补，直接从片段开头算
            this.next = 0;
        } else if (time < this.time) {
            // 循环回卷：先把上一轮剩下的补完，再把游标归零
            if (sink != null) {
                for (int i = this.next; i < keyframes.size(); i++) {
                    fire(keyframes.get(i), sink);
                }
            }
            this.next = 0;
        }
        while (this.next < keyframes.size() && keyframes.get(this.next).timestamp <= time) {
            if (sink != null) {
                fire(keyframes.get(this.next), sink);
            }
            this.next++;
        }
        this.time = time;
    }

    /** 片段重播（换片段、重进状态）时归零，让下一帧从开头重新触发。 */
    public void reset() {
        this.next = 0;
        this.time = Float.NaN;
    }

    private static void fire(RawYsmModel.RawSoundEffect keyframe, SoundSink sink) {
        if (keyframe == null || keyframe.effectName == null) {
            return;
        }
        sink.play(keyframe.effectName);
    }

    /** 音效出口：把名字交给 {@link ModelSound} 解析成自带 ogg 或原版事件。 */
    @FunctionalInterface
    public interface SoundSink {
        void play(String effectName);
    }
}
