package me.zuogeren.slimefunhelperplus.module.custommodel.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;

/**
 * YSM 动画控制器状态机（对应 {@code player.parallel_0} / {@code player.new} 等槽位）。
 * 每帧按 {@code transitions} 顺序取首条成立跳转（跳过无动画的中间空态），输出新状态中所有成立的
 * {@code animations} 并行播放；跳转时依次执行 {@code onExit}/{@code onEntry}，条件求值复用
 * {@link MolangExpression}（未知量按 NaN 判假）。
 */
public final class ModelController {

    /** 一条「动画名 → 条件」；条件为空表示无条件成立。 */
    public record Choice(String animation, MolangExpression.Expr condition) {}

    /** 一条「目标状态 → 条件」。 */
    public record Transition(String target, MolangExpression.Expr condition) {}

    /**
     * 目标状态的过渡混合数据（{@code blend_transition} / {@code blend_via_shortest_path}）。
     * {@code seconds} 单位为秒；对象曲线展开到 {@code times}/{@code progress}（新姿态占比 0..1）；
     * 标量 0 与未声明在二进制中同形，均置 {@code declared = false}。
     */
    public record Blend(float seconds, boolean shortestPath, float[] times, float[] progress,
            boolean declared) {

        static final float[] EMPTY = new float[0];

        /** 未声明过渡：硬切。 */
        public static final Blend NONE = new Blend(0.0F, false, EMPTY, EMPTY, false);

        /** 过渡进度 0..1；时长 0 时恒为 1（SPM 的 {@code TicksInterpolator(0)} 同样直接返回 1）。 */
        public float weight(float elapsedSeconds) {
            if (this.times.length == 0) {
                if (this.seconds <= 0.0F) {
                    return 1.0F;
                }
                return Math.min(1.0F, Math.max(0.0F, elapsedSeconds / this.seconds));
            }
            if (elapsedSeconds <= this.times[0]) {
                return this.progress[0];
            }
            for (int i = 1; i < this.times.length; i++) {
                if (elapsedSeconds <= this.times[i]) {
                    float span = this.times[i] - this.times[i - 1];
                    float ratio = span <= 0.0F ? 1.0F : (elapsedSeconds - this.times[i - 1]) / span;
                    return this.progress[i - 1] + (this.progress[i] - this.progress[i - 1]) * ratio;
                }
            }
            return this.progress[this.progress.length - 1];
        }
    }

    public record State(String name, List<Choice> animations, List<Transition> transitions,
            List<MolangExpression.Statement> onEntry, List<MolangExpression.Statement> onExit,
            Blend blend) {}

    /** 片段时间查询：判断「本状态里的动画播完没有」，实现方拿的是模型自己的片段表。 */
    public interface Lengths {
        float of(String animation);
    }

    /**
     * 由 {@code ModelRuntime} 代码侧直接驱动的槽位；模型内嵌同名默认状态机时整条忽略以免重复叠加。
     * {@code pre_*} / {@code post_*} 由模型控制器自行驱动，不在此集合内。
     */
    private static final Set<String> CODE_SLOTS = Set.of(
            "main", "hold_mainhand", "hold_offhand", "swing", "use");

    /** 一帧内最多连跳几次（YSM 用 skipPathSet 防环，这里再加一道次数上限）。 */
    private static final int MAX_CHAIN = 8;

    private final String slot;
    private final List<State> states;
    /** 当前状态里条件成立、正在播的动画名。 */
    private final List<String> playing = new ArrayList<>();
    private String current;
    /** 进入当前状态的时刻（秒）：状态里所有动画共用一个起点。 */
    private float stateStart = Float.NaN;
    /** 最近一次进入的状态与它的来源（首帧进入时来源为 {@code null}）。 */
    private String lastFrom;
    private String lastTo;

    private ModelController(String slot, List<State> states, String current) {
        this.slot = slot;
        this.states = states;
        this.current = current;
    }

    /** 槽名（去掉 {@code player.} 前缀），例如 {@code parallel_0}；解析不出就返回空串。 */
    public String slot() {
        return slot;
    }

    /** 该槽是否由代码侧驱动，模型自带的同名控制器应整条忽略。 */
    public static boolean isCodeDriven(String slot) {
        return CODE_SLOTS.contains(slot);
    }

    public static ModelController parse(RawYsmModel.RawAnimationController source) {
        if (source == null || source.states == null || source.states.isEmpty()) {
            return null;
        }
        List<State> parsed = new ArrayList<>(source.states.size());
        for (RawYsmModel.RawControllerState state : source.states) {
            if (state == null || state.name == null) {
                continue;
            }
            List<Choice> animations = new ArrayList<>();
            if (state.animations != null) {
                for (Map.Entry<String, String> entry : state.animations) {
                    if (entry.getKey() != null && !entry.getKey().isEmpty()) {
                        animations.add(new Choice(entry.getKey(), compile(entry.getValue())));
                    }
                }
            }
            List<Transition> transitions = new ArrayList<>();
            if (state.transitions != null) {
                for (Map.Entry<String, String> entry : state.transitions) {
                    if (entry.getKey() != null && !entry.getKey().isEmpty()) {
                        transitions.add(new Transition(entry.getKey(), compile(entry.getValue())));
                    }
                }
            }
            parsed.add(new State(state.name, animations, transitions,
                    program(state.onEntry), program(state.onExit), blend(state)));
        }
        if (parsed.isEmpty()) {
            return null;
        }
        String slot = slotOf(source.animationName);
        String initial = source.initialState;
        if (initial == null || initial.isEmpty() || find(parsed, initial) == null) {
            initial = parsed.get(0).name();
        }
        return new ModelController(slot, parsed, initial);
    }

    private static String slotOf(String controllerName) {
        if (controllerName == null) {
            return "";
        }
        int dot = controllerName.lastIndexOf('.');
        return dot < 0 ? controllerName : controllerName.substring(dot + 1);
    }

    private static MolangExpression.Expr compile(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        try {
            return MolangExpression.of(source);
        } catch (RuntimeException error) {
            return null;
        }
    }

    private static List<MolangExpression.Statement> program(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return List.of();
        }
        List<MolangExpression.Statement> compiled = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            compiled.addAll(MolangExpression.statements(line));
        }
        return compiled;
    }

    /**
     * 解析目标状态的 {@code blend_transition}（秒或分段曲线，转换为新姿态占比 0..1）与 {@code blend_via_shortest_path}。
     * 二进制未区分显式 0 与未写，仅曲线或非零标量置 {@code declared = true}；兜底时长由调用方传入。
     */
    private static Blend blend(RawYsmModel.RawControllerState state) {
        boolean shortest = state.blendViaShortestPath;
        Map<Float, Float> points = state.blendTransitions;
        if (points != null && !points.isEmpty()) {
            // 键序不可信：二进制按写入顺序、JSON 按对象顺序，都不保证升序
            List<Float> keys = new ArrayList<>(points.keySet());
            keys.sort(Float::compare);
            int size = keys.size();
            float[] times = new float[size];
            float[] progress = new float[size];
            for (int i = 0; i < size; i++) {
                float key = keys.get(i);
                times[i] = key;
                progress[i] = 1.0F - points.get(key);
            }
            return new Blend(times[size - 1], shortest, times, progress, true);
        }
        float seconds = state.blendTransitionValue;
        return new Blend(seconds, shortest, Blend.EMPTY, Blend.EMPTY, seconds != 0.0F);
    }

    private static boolean holds(MolangExpression.Expr condition, float animTime, float lifeTime) {
        return condition == null || condition.eval(animTime, lifeTime) > 0.5F;
    }

    private static State find(List<State> states, String name) {
        for (State state : states) {
            if (state.name().equals(name)) {
                return state;
            }
        }
        return null;
    }

    private State stateOf(String name) {
        return find(states, name);
    }

    /** 进入当前状态后过了多久（秒）。 */
    public float stateStart() {
        return stateStart;
    }

    /** 当前状态名；还没 tick 过时是初始状态。 */
    public String currentState() {
        return current;
    }

    /** 返回进入目标 {@code state} 的过渡数据（挂在目标状态上）；状态不存在时返回 {@link Blend#NONE}。 */
    public Blend blendInto(String fromState, String state) {
        State target = stateOf(state);
        return target == null ? Blend.NONE : target.blend();
    }

    /** 返回切入 {@code toState} 的过渡时长（秒）；未声明时使用 {@code fallbackSeconds}（与 SPM 一致传 0.0F 硬切）。 */
    public float transitionSeconds(String fromState, String toState, float fallbackSeconds) {
        Blend blend = blendInto(fromState, toState);
        return blend.declared() ? blend.seconds() : fallbackSeconds;
    }

    /** 同 {@link #transitionSeconds(String, String, float)}，未声明时取 0（硬切）。 */
    public float transitionSeconds(String fromState, String toState) {
        return transitionSeconds(fromState, toState, 0.0F);
    }

    /** 从 {@code fromState} 切到 {@code toState} 是否走最短欧拉路径（{@code blend_via_shortest_path}）。 */
    public boolean shortestPath(String fromState, String toState) {
        return blendInto(fromState, toState).shortestPath();
    }

    /** 最近一次 {@link #tick} 跳转的来源状态；首帧进入或尚未 tick 时为 {@code null}。 */
    public String lastFrom() {
        return lastFrom;
    }

    /** 最近一次跳转的目标状态（= 当前状态）；还没 tick 过时为 {@code null}。 */
    public String lastTo() {
        return lastTo;
    }

    /** 最近一次跳转的过渡数据；首帧进入返回 {@link Blend#NONE}。 */
    public Blend lastBlend() {
        return lastFrom == null ? Blend.NONE : blendInto(lastFrom, lastTo);
    }

    /** 推进一帧并返回本帧应播的动画列表（同一状态内共用 {@link #stateStart()} 起点）。 */
    public List<String> tick(float ageSeconds, Lengths lengths) {
        State state = stateOf(current);
        boolean missing = state == null;
        boolean entered = false;
        if (missing) {
            if (states.isEmpty()) {
                return List.of();
            }
            state = states.get(0);
        }
        // 第一帧（或状态名在模型里不存在）也要走一次「进入」：状态时间从这里起算
        if (missing || !Float.isFinite(stateStart)) {
            enter(state, ageSeconds);
            entered = true;
        }
        if (!entered) {
            // 「播完没有」判的是上一帧算出来的 playing；YSM 也是拿动画播放器的状态判跳转
            bindFinished(ageSeconds, lengths);
            Set<String> visited = new HashSet<>(4);
            visited.add(state.name());
            for (int step = 0; step < MAX_CHAIN; step++) {
                Transition taken = null;
                float elapsed = elapsed(ageSeconds);
                for (Transition transition : state.transitions()) {
                    if (holds(transition.condition(), elapsed, ageSeconds)) {
                        taken = transition;
                        break;
                    }
                }
                if (taken == null) {
                    break;
                }
                State target = stateOf(taken.target());
                if (target == null || !visited.add(target.name())) {
                    break;
                }
                exit(state, ageSeconds);
                enter(target, ageSeconds);
                state = target;
                // 空状态不用停一帧：YSM 的 updateState 在 activeAnimationPlayerSize==0 时接着跳
                if (!state.animations().isEmpty()) {
                    bindFinished(ageSeconds, lengths);
                    break;
                }
                bindFinished(ageSeconds, lengths);
            }
        }
        playing.clear();
        float elapsed = elapsed(ageSeconds);
        for (Choice choice : state.animations()) {
            if (holds(choice.condition(), elapsed, ageSeconds)) {
                playing.add(choice.animation());
            }
        }
        return playing;
    }

    /** 交完本帧结果就撤掉绑定：别的层（主体态、手部、物理）不该借到控制器的标志位。 */
    public void finishFrame() {
        MolangVariables.clearControllerState();
    }

    private float elapsed(float ageSeconds) {
        return Float.isFinite(stateStart) ? Math.max(0.0F, ageSeconds - stateStart) : 0.0F;
    }

    private void enter(State state, float ageSeconds) {
        // 首帧进入不算跳转：没有「从哪来」，也不该被当成一次混合
        lastFrom = Float.isFinite(stateStart) ? current : null;
        lastTo = state.name();
        current = state.name();
        stateStart = ageSeconds;
        playing.clear();
        for (MolangExpression.Statement statement : state.onEntry()) {
            statement.run(0.0F, ageSeconds);
        }
    }

    private void exit(State state, float ageSeconds) {
        float elapsed = elapsed(ageSeconds);
        for (MolangExpression.Statement statement : state.onExit()) {
            statement.run(elapsed, ageSeconds);
        }
    }

    /**
     * 将本状态动画完成度写入 Molang 上下文：无生效动画时 all/any 均真；循环动画播完一轮后视为完成。
     */
    private void bindFinished(float ageSeconds, Lengths lengths) {
        if (playing.isEmpty()) {
            MolangVariables.bindControllerState(true, true);
            return;
        }
        float elapsed = elapsed(ageSeconds);
        boolean all = true;
        boolean any = false;
        for (String animation : playing) {
            float length = lengths.of(animation);
            boolean finished = length <= 0.0F || elapsed >= length;
            all &= finished;
            any |= finished;
        }
        MolangVariables.bindControllerState(all, any);
    }
}
