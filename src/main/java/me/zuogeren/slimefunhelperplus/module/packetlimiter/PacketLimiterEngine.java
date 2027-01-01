package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import io.netty.channel.Channel;
import io.netty.util.concurrent.ScheduledFuture;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.Nullable;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketStorage;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.CommonPacketTypes;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.resources.Identifier;

/**
 * 数据包限流核心引擎：按连接维护 1 秒滑动窗口硬顶与 50ms（单刻）突发步幅，
 * 所有出站队列与定时排空均严格运行在连接所属的 Netty EventLoop 上，避免跨线程乱序与竞态。
 */
public final class PacketLimiterEngine {
    public static final int HISTORY_CAPACITY = 60;

    private static final long ONE_SECOND_NS = 1_000_000_000L;
    private static final long ONE_TICK_NS = 50_000_000L;
    private static final long BUCKET_SPAN_NS = 100_000_000L;
    private static final long HISTORY_SAMPLE_INTERVAL_NS = 200_000_000L;
    private static final long MIN_SCHEDULE_DELAY_NS = 1_000_000L;
    private static final long ACTIVE_HIGHLIGHT_NS = 600_000_000L;
    private static final long DROP_HIGHLIGHT_NS = 1_500_000_000L;
    private static final int PRIORITY_QUEUE_FLOOR = 256;

    @FunctionalInterface
    public interface RawBatchSender {
        void send(List<PacketStorage.Send> batch, Connection connection);
    }

    @FunctionalInterface
    public interface AlertCallback {
        void onAlert(AlertType type, int currentPps, int limit, int queued, long droppedCount);
    }

    public enum AlertType {
        THROTTLED,
        QUEUE_DROPPED,
        MODE_DROPPED
    }

    public record LimiterConfig(
            boolean enabled,
            int maxPacketsPerSecond,
            int burstPerTick,
            PacketOverflowMode overflowMode,
            int maxQueueSize,
            CustomPacketMode customPacketMode,
            Set<String> customPacketNames) {

        public static final LimiterConfig DISABLED = new LimiterConfig(
                false,
                450,
                35,
                PacketOverflowMode.QUEUE_PRIORITY,
                500,
                CustomPacketMode.PRIORITY_COUNTED,
                Collections.emptySet());

        public boolean isLimitingActive() {
            return enabled && maxPacketsPerSecond > 0;
        }
    }

    public record TelemetrySnapshot(
            boolean enabled,
            boolean singleplayerBypassed,
            boolean serverExempt,
            boolean drainingAfterDisable,
            int effectiveLimit,
            int currentPps,
            int peakPps,
            int queuedTotal,
            int queuedPriority,
            int queuedNormal,
            long totalDropped,
            boolean throttlingNow,
            boolean droppingNow) {

        public boolean isThrottlingOrQueued() {
            return queuedTotal > 0 || throttlingNow || droppingNow || drainingAfterDisable;
        }
    }

    private enum PacketClass {
        CRITICAL_DIRECT,
        BYPASS_UNCOUNTED,
        KEEP_ALIVE,
        PRIORITY_COUNTED,
        NORMAL
    }

    private volatile LimiterConfig config = LimiterConfig.DISABLED;
    private volatile AlertCallback alertCallback;

    // 仅在 Netty EventLoop 上读写；断线/换连接时整体替换
    @Nullable
    private volatile ConnectionState activeState;

    // 供主线程/渲染线程读取的最新运行态
    private volatile boolean lastSingleplayerBypassed;
    private volatile int lastQueuedPriority;
    private volatile int lastQueuedNormal;
    private volatile boolean lastDrainingAfterDisable;
    private volatile long lastThrottleNanos;
    private volatile long lastDropNanos;
    private volatile long lastTotalDropped;
    private volatile int lastEffectiveLimit = 450;

    // 10 个 100ms 单调时钟桶构成无停滞的实时 1 秒计数器（供 HUD 与提示跨线程读取，不受系统壁钟回拨影响）
    private final long rateBaseNanos = System.nanoTime();
    private final Object rateLock = new Object();
    private final long[] bucketEpochs = new long[10];
    private final int[] bucketCounts = new int[10];
    private final int[] historyPps = new int[HISTORY_CAPACITY];
    private int historyCursor = 0;
    private int historyCount = 0;
    private long lastHistorySampleNs = 0L;
    private boolean hasHistorySample = false;

    public PacketLimiterEngine() {
        Arrays.fill(bucketEpochs, -1L);
    }

    public void setAlertCallback(@Nullable AlertCallback callback) {
        this.alertCallback = callback;
    }

    public void updateConfig(LimiterConfig newConfig) {
        this.config = newConfig == null ? LimiterConfig.DISABLED : newConfig;
        if (newConfig != null && newConfig.maxPacketsPerSecond() > 0) {
            this.lastEffectiveLimit = newConfig.maxPacketsPerSecond();
        }
    }

    /**
     * 拦截 {@link PacketManager} 写出到连接前的一批出站包。
     *
     * @return {@code true} 表示已由限流引擎接管（发送/排队/丢弃），调用方应取消原写流程；{@code false} 表示直接放行。
     */
    public boolean onOutboundBatch(
            List<PacketStorage.Send> batch, Connection conn, RawBatchSender rawSender) {
        if (batch == null || batch.isEmpty() || conn == null || !conn.isConnected()) {
            return false;
        }

        if (conn.isMemoryConnection()) {
            this.lastSingleplayerBypassed = true;
            clearActiveStateIfMatches(conn);
            if (this.config.enabled()) {
                recordBuckets(batch.size());
            }
            return false;
        }
        this.lastSingleplayerBypassed = false;

        LimiterConfig cfg = this.config;
        ConnectionState state = getOrCreateState(conn);
        boolean active = cfg.isLimitingActive();

        // 未启用且无历史积压：零开销直通，仅更新实时统计供模块停用前/豁免服观测
        boolean passthrough;
        synchronized (state) {
            passthrough = !active && state.isQueueEmpty();
            if (passthrough) {
                state.cancelDrainTask();
            }
        }
        if (passthrough) {
            this.lastDrainingAfterDisable = false;
            this.lastQueuedPriority = 0;
            this.lastQueuedNormal = 0;
            if (cfg.enabled()) {
                // 已开模块但当前服设为 0（豁免）：仍记录真实发包速率方便 HUD 观测
                recordBuckets(batch.size());
            }
            return false;
        }

        long now = System.nanoTime();
        int limit;
        int burst;
        PacketOverflowMode mode;
        int maxQueue;
        boolean gracefulDraining = !active;
        if (active) {
            limit = Math.max(1, cfg.maxPacketsPerSecond());
            burst = Math.max(1, cfg.burstPerTick());
            mode = cfg.overflowMode();
            maxQueue = Math.max(0, cfg.maxQueueSize());
            this.lastEffectiveLimit = limit;
        } else {
            // 关闭模块或切到豁免服时，按关停前速率平滑排空已有积压，避免瞬间爆包被踢
            limit = 1;
            burst = 1;
            mode = cfg.overflowMode() == PacketOverflowMode.QUEUE_STRICT
                    ? PacketOverflowMode.QUEUE_STRICT
                    : PacketOverflowMode.QUEUE_PRIORITY;
            maxQueue = Math.max(0, cfg.maxQueueSize());
        }

        List<PacketStorage.Send> immediateSend = null;
        int countedSentNow = 0;
        boolean throttledThisBatch = false;
        boolean queueDroppedThisBatch = false;
        boolean modeDroppedThisBatch = false;
        int windowSizeAfter;
        int queuedTotalAfter;
        long totalDroppedAfter;

        synchronized (state) {
            if (active) {
                state.drainLimitPerSecond = limit;
                state.drainBurstPerTick = burst;
            } else {
                limit = Math.max(1, state.drainLimitPerSecond);
                burst = Math.max(1, state.drainBurstPerTick);
            }
            int effectiveTickCap = computeEffectiveTickCap(limit, burst);

            state.pruneWindows(now);

            for (int i = 0, size = batch.size(); i < size; i++) {
                PacketStorage.Send pkt = batch.get(i);
                PacketClass pktClass = classify(pkt, cfg);

                if (pktClass == PacketClass.CRITICAL_DIRECT) {
                    immediateSend = appendTo(immediateSend, pkt, size);
                    state.recordSent(now);
                    countedSentNow++;
                    continue;
                }
                if (pktClass == PacketClass.BYPASS_UNCOUNTED) {
                    immediateSend = appendTo(immediateSend, pkt, size);
                    continue;
                }

                if (mode == PacketOverflowMode.DROP && !gracefulDraining) {
                    if (pktClass == PacketClass.KEEP_ALIVE) {
                        // 丢弃模式下心跳包强制放行并计入配额，避免因限流超时掉线
                        immediateSend = appendTo(immediateSend, pkt, size);
                        state.recordSent(now);
                        countedSentNow++;
                    } else if (pktClass == PacketClass.PRIORITY_COUNTED) {
                        if (state.priorityQueue.isEmpty() && state.hasQuota(limit, effectiveTickCap)) {
                            immediateSend = appendTo(immediateSend, pkt, size);
                            state.recordSent(now);
                            countedSentNow++;
                        } else {
                            throttledThisBatch = true;
                            int priorityCap = Math.max(PRIORITY_QUEUE_FLOOR, maxQueue);
                            if (state.priorityQueue.size() < priorityCap) {
                                state.priorityQueue.addLast(pkt);
                            } else {
                                state.totalDropped++;
                                modeDroppedThisBatch = true;
                            }
                        }
                    } else {
                        if (state.priorityQueue.isEmpty()
                                && state.normalQueue.isEmpty()
                                && state.hasQuota(limit, effectiveTickCap)) {
                            immediateSend = appendTo(immediateSend, pkt, size);
                            state.recordSent(now);
                            countedSentNow++;
                        } else {
                            state.totalDropped++;
                            modeDroppedThisBatch = true;
                            throttledThisBatch = true;
                        }
                    }
                    continue;
                }

                if (mode == PacketOverflowMode.QUEUE_STRICT) {
                    if (state.priorityQueue.isEmpty()
                            && state.normalQueue.isEmpty()
                            && state.hasQuota(limit, effectiveTickCap)) {
                        immediateSend = appendTo(immediateSend, pkt, size);
                        state.recordSent(now);
                        countedSentNow++;
                    } else {
                        throttledThisBatch = true;
                        if (pktClass == PacketClass.KEEP_ALIVE
                                || maxQueue == 0
                                || state.normalQueue.size() < maxQueue) {
                            state.normalQueue.addLast(pkt);
                        } else {
                            state.totalDropped++;
                            queueDroppedThisBatch = true;
                        }
                    }
                    continue;
                }

                // QUEUE_PRIORITY（默认模式）
                if (pktClass == PacketClass.KEEP_ALIVE || pktClass == PacketClass.PRIORITY_COUNTED) {
                    if (state.priorityQueue.isEmpty() && state.hasQuota(limit, effectiveTickCap)) {
                        immediateSend = appendTo(immediateSend, pkt, size);
                        state.recordSent(now);
                        countedSentNow++;
                    } else {
                        throttledThisBatch = true;
                        int priorityCap = maxQueue == 0 ? Integer.MAX_VALUE : Math.max(PRIORITY_QUEUE_FLOOR, maxQueue);
                        if (pktClass == PacketClass.KEEP_ALIVE || state.priorityQueue.size() < priorityCap) {
                            state.priorityQueue.addLast(pkt);
                        } else {
                            state.totalDropped++;
                            queueDroppedThisBatch = true;
                        }
                    }
                } else {
                    if (state.priorityQueue.isEmpty()
                            && state.normalQueue.isEmpty()
                            && state.hasQuota(limit, effectiveTickCap)) {
                        immediateSend = appendTo(immediateSend, pkt, size);
                        state.recordSent(now);
                        countedSentNow++;
                    } else {
                        throttledThisBatch = true;
                        if (maxQueue == 0 || state.normalQueue.size() < maxQueue) {
                            state.normalQueue.addLast(pkt);
                        } else {
                            state.totalDropped++;
                            queueDroppedThisBatch = true;
                        }
                    }
                }
            }

            boolean droppedByMissingChannel = false;
            if (!state.isQueueEmpty()) {
                if (state == this.activeState) {
                    droppedByMissingChannel = scheduleDrain(state, now, limit, effectiveTickCap, rawSender);
                } else {
                    state.clearAll();
                }
            } else {
                state.cancelDrainTask();
            }

            if (state == this.activeState) {
                publishState(
                        state,
                        now,
                        gracefulDraining && !state.isQueueEmpty(),
                        throttledThisBatch,
                        queueDroppedThisBatch || modeDroppedThisBatch || droppedByMissingChannel);
            }
            windowSizeAfter = state.window1s.size();
            queuedTotalAfter = state.queuedTotal();
            totalDroppedAfter = state.totalDropped;
        }

        if (immediateSend != null && !immediateSend.isEmpty()) {
            rawSender.send(immediateSend, conn);
        }
        if (countedSentNow > 0) {
            recordBuckets(countedSentNow);
        }

        if (queueDroppedThisBatch) {
            fireAlert(AlertType.QUEUE_DROPPED, windowSizeAfter, limit, queuedTotalAfter, totalDroppedAfter);
        } else if (modeDroppedThisBatch) {
            fireAlert(AlertType.MODE_DROPPED, windowSizeAfter, limit, queuedTotalAfter, totalDroppedAfter);
        } else if (throttledThisBatch) {
            fireAlert(AlertType.THROTTLED, windowSizeAfter, limit, queuedTotalAfter, totalDroppedAfter);
        }
        return true;
    }

    /** 断线或重新进入配置阶段时清空积压并重置统计，防止旧世界包发往新阶段。 */
    public void onConnectionReset() {
        ConnectionState state = this.activeState;
        this.activeState = null;
        if (state != null) {
            state.clearAll();
        }
        this.lastQueuedPriority = 0;
        this.lastQueuedNormal = 0;
        this.lastDrainingAfterDisable = false;
        this.lastThrottleNanos = 0L;
        this.lastDropNanos = 0L;
        this.lastTotalDropped = 0L;
        synchronized (rateLock) {
            Arrays.fill(bucketEpochs, -1L);
            Arrays.fill(bucketCounts, 0);
            Arrays.fill(historyPps, 0);
            historyCursor = 0;
            historyCount = 0;
            lastHistorySampleNs = 0L;
            hasHistorySample = false;
        }
    }

    /** 切维度时清空过期普通世界动作积压，保留保活与聊天优先队列。 */
    public void onDimensionChange() {
        ConnectionState state = this.activeState;
        if (state == null) {
            return;
        }
        int priSize;
        boolean draining;
        synchronized (state) {
            if (state != this.activeState) {
                return;
            }
            state.normalQueue.clear();
            if (state.isQueueEmpty()) {
                state.cancelDrainTask();
            }
            priSize = state.priorityQueue.size();
            draining = !this.config.isLimitingActive() && !state.isQueueEmpty();
        }
        this.lastQueuedPriority = priSize;
        this.lastQueuedNormal = 0;
        this.lastDrainingAfterDisable = draining;
    }

    /** 主线程每 tick 调用：以 200ms 间隔采样速率历史，供 HUD 实时曲线绘制。 */
    public void onClientTick() {
        long nowNs = System.nanoTime();
        synchronized (rateLock) {
            if (hasHistorySample && (nowNs - lastHistorySampleNs) < HISTORY_SAMPLE_INTERVAL_NS) {
                return;
            }
            hasHistorySample = true;
            lastHistorySampleNs = nowNs;
            int pps = computeCurrentPpsLocked(nowNs);
            historyPps[historyCursor] = pps;
            historyCursor = (historyCursor + 1) % HISTORY_CAPACITY;
            if (historyCount < HISTORY_CAPACITY) {
                historyCount++;
            }
        }
    }

    /** 获取当前只读状态快照（线程安全，供 HUD、模块动态标签与断线诊断使用）。 */
    public TelemetrySnapshot snapshot() {
        LimiterConfig cfg = this.config;
        long nowNs = System.nanoTime();
        int currentPps;
        int peakPps;
        synchronized (rateLock) {
            currentPps = computeCurrentPpsLocked(nowNs);
            peakPps = currentPps;
            for (int i = 0; i < historyCount; i++) {
                if (historyPps[i] > peakPps) {
                    peakPps = historyPps[i];
                }
            }
        }
        int qPri = this.lastQueuedPriority;
        int qNorm = this.lastQueuedNormal;
        boolean throttling = this.lastThrottleNanos != 0L && (nowNs - this.lastThrottleNanos) <= ACTIVE_HIGHLIGHT_NS;
        boolean dropping = this.lastDropNanos != 0L && (nowNs - this.lastDropNanos) <= DROP_HIGHLIGHT_NS;
        boolean serverExempt = cfg.enabled() && cfg.maxPacketsPerSecond() <= 0;
        int limitDisplay = cfg.maxPacketsPerSecond() > 0 ? cfg.maxPacketsPerSecond() : this.lastEffectiveLimit;
        return new TelemetrySnapshot(
                cfg.enabled(),
                this.lastSingleplayerBypassed,
                serverExempt,
                this.lastDrainingAfterDisable,
                limitDisplay,
                currentPps,
                peakPps,
                qPri + qNorm,
                qPri,
                qNorm,
                this.lastTotalDropped,
                throttling,
                dropping);
    }

    /** 拷贝按时间从旧到新排列的最近速率采样（最多 {@link #HISTORY_CAPACITY} 个点）。 */
    public int copyHistory(int[] dest) {
        if (dest == null || dest.length == 0) {
            return 0;
        }
        synchronized (rateLock) {
            int count = Math.min(historyCount, dest.length);
            int start = (historyCursor - count + HISTORY_CAPACITY) % HISTORY_CAPACITY;
            for (int i = 0; i < count; i++) {
                dest[i] = historyPps[(start + i) % HISTORY_CAPACITY];
            }
            return count;
        }
    }

    private ConnectionState getOrCreateState(Connection conn) {
        ConnectionState existing = this.activeState;
        if (existing != null && existing.connection == conn) {
            return existing;
        }
        if (existing != null) {
            existing.clearAll();
        }
        LimiterConfig cfg = this.config;
        ConnectionState created = new ConnectionState(
                conn, Math.max(1, cfg.maxPacketsPerSecond()), Math.max(1, cfg.burstPerTick()));
        this.activeState = created;
        return created;
    }

    private void clearActiveStateIfMatches(Connection conn) {
        ConnectionState existing = this.activeState;
        if (existing != null && existing.connection == conn) {
            existing.clearAll();
            this.activeState = null;
            this.lastQueuedPriority = 0;
            this.lastQueuedNormal = 0;
            this.lastDrainingAfterDisable = false;
        }
    }

    /**
     * 调度下一次排空任务（调用方须已持有 {@code state} 锁）。
     *
     * @return 若因连接断开或通道缺失而丢弃了队列包则返回 {@code true}
     */
    private boolean scheduleDrain(
            ConnectionState state, long now, int limit, int effectiveTickCap, RawBatchSender rawSender) {
        if (state.drainTask != null && !state.drainTask.isDone()) {
            return false;
        }
        Channel channel = state.connection instanceof ConnectionChannelAccess access
                ? access.sfhplus$getChannel()
                : null;
        if (!state.connection.isConnected() || channel == null) {
            int dropped = state.queuedTotal();
            if (dropped > 0) {
                state.totalDropped += dropped;
            }
            state.clearAll();
            return dropped > 0;
        }
        long waitNs = state.computeWaitNanos(now, limit, effectiveTickCap);
        state.drainTask = channel.eventLoop().schedule(
                () -> drainOnEventLoop(state, rawSender), waitNs, TimeUnit.NANOSECONDS);
        return false;
    }

    private void drainOnEventLoop(ConnectionState state, RawBatchSender rawSender) {
        List<PacketStorage.Send> releaseBatch = null;
        long now;
        synchronized (state) {
            state.drainTask = null;
            if (state != this.activeState || !state.connection.isConnected()) {
                state.clearAll();
                return;
            }

            LimiterConfig cfg = this.config;
            boolean active = cfg.isLimitingActive();
            int limit = active ? Math.max(1, cfg.maxPacketsPerSecond()) : Math.max(1, state.drainLimitPerSecond);
            int burst = active ? Math.max(1, cfg.burstPerTick()) : Math.max(1, state.drainBurstPerTick);
            if (active) {
                state.drainLimitPerSecond = limit;
                state.drainBurstPerTick = burst;
            }
            int effectiveTickCap = computeEffectiveTickCap(limit, burst);

            now = System.nanoTime();
            state.pruneWindows(now);

            while (!state.priorityQueue.isEmpty() && state.hasQuota(limit, effectiveTickCap)) {
                PacketStorage.Send pkt = state.priorityQueue.pollFirst();
                releaseBatch = appendTo(releaseBatch, pkt, 16);
                state.recordSent(now);
            }
            while (state.priorityQueue.isEmpty()
                    && !state.normalQueue.isEmpty()
                    && state.hasQuota(limit, effectiveTickCap)) {
                PacketStorage.Send pkt = state.normalQueue.pollFirst();
                releaseBatch = appendTo(releaseBatch, pkt, 32);
                state.recordSent(now);
            }

            boolean droppedByMissingChannel = false;
            if (!state.isQueueEmpty()) {
                droppedByMissingChannel = scheduleDrain(state, now, limit, effectiveTickCap, rawSender);
            }
            publishState(state, now, !active && !state.isQueueEmpty(), !state.isQueueEmpty(), droppedByMissingChannel);
        }

        if (releaseBatch != null && !releaseBatch.isEmpty()) {
            rawSender.send(releaseBatch, state.connection);
            recordBuckets(releaseBatch.size());
        }
    }

    private void publishState(
            ConnectionState state,
            long now,
            boolean drainingAfterDisable,
            boolean throttled,
            boolean dropped) {
        this.lastQueuedPriority = state.priorityQueue.size();
        this.lastQueuedNormal = state.normalQueue.size();
        this.lastDrainingAfterDisable = drainingAfterDisable;
        this.lastTotalDropped = state.totalDropped;
        if (throttled) {
            this.lastThrottleNanos = now;
        }
        if (dropped) {
            this.lastDropNanos = now;
        }
    }

    private void fireAlert(AlertType type, int currentPps, int limit, int queued, long totalDropped) {
        AlertCallback cb = this.alertCallback;
        if (cb != null) {
            cb.onAlert(type, currentPps, limit, queued, totalDropped);
        }
    }

    private void recordBuckets(int count) {
        if (count <= 0) {
            return;
        }
        long epoch = Math.max(0L, (System.nanoTime() - rateBaseNanos) / BUCKET_SPAN_NS);
        int idx = (int) (epoch % 10L);
        synchronized (rateLock) {
            if (bucketEpochs[idx] != epoch) {
                bucketEpochs[idx] = epoch;
                bucketCounts[idx] = count;
            } else {
                bucketCounts[idx] += count;
            }
        }
    }

    private int computeCurrentPpsLocked(long nowNs) {
        long currentEpoch = Math.max(0L, (nowNs - rateBaseNanos) / BUCKET_SPAN_NS);
        long minEpoch = Math.max(0L, currentEpoch - 9L);
        int sum = 0;
        for (int i = 0; i < 10; i++) {
            if (bucketEpochs[i] >= minEpoch && bucketEpochs[i] <= currentEpoch) {
                sum += bucketCounts[i];
            }
        }
        return sum;
    }

    private static int computeEffectiveTickCap(int limitPerSecond, int burstPerTick) {
        int steadyPerTick = (limitPerSecond + 19) / 20;
        return Math.min(limitPerSecond, Math.max(burstPerTick, steadyPerTick));
    }

    private static PacketClass classify(PacketStorage.Send pkt, LimiterConfig cfg) {
        PacketType<?> type = pkt.packetType();
        if (type == null) {
            return PacketClass.NORMAL;
        }
        if (type == GamePacketTypes.SERVERBOUND_CONFIGURATION_ACKNOWLEDGED) {
            return PacketClass.CRITICAL_DIRECT;
        }
        if (matchesCustom(type, cfg.customPacketNames())) {
            return cfg.customPacketMode() == CustomPacketMode.BYPASS_UNCOUNTED
                    ? PacketClass.BYPASS_UNCOUNTED
                    : PacketClass.PRIORITY_COUNTED;
        }
        if (type == CommonPacketTypes.SERVERBOUND_KEEP_ALIVE) {
            return PacketClass.KEEP_ALIVE;
        }
        if (PacketManager.isAsyncOrNotTransactionC2SPacket(type)) {
            return PacketClass.PRIORITY_COUNTED;
        }
        return PacketClass.NORMAL;
    }

    private static boolean matchesCustom(PacketType<?> type, Set<String> customNames) {
        if (customNames == null || customNames.isEmpty()) {
            return false;
        }
        Identifier id = type.id();
        String path = id.getPath().toLowerCase(Locale.ROOT);
        if (customNames.contains(path)) {
            return true;
        }
        String full = id.toString().toLowerCase(Locale.ROOT);
        return customNames.contains(full);
    }

    private static List<PacketStorage.Send> appendTo(
            @Nullable List<PacketStorage.Send> list, PacketStorage.Send item, int initialCapacity) {
        if (list == null) {
            list = new ArrayList<>(Math.min(initialCapacity, 64));
        }
        list.add(item);
        return list;
    }

    /** 单连接的限流状态机；队列、滑动窗口与定时任务读写均以本实例作为互斥锁保护。 */
    private static final class ConnectionState {
        final Connection connection;
        final LongRing window1s = new LongRing(1024);
        final LongRing windowTick = new LongRing(128);
        final ArrayDeque<PacketStorage.Send> priorityQueue = new ArrayDeque<>(32);
        final ArrayDeque<PacketStorage.Send> normalQueue = new ArrayDeque<>(256);

        @Nullable
        ScheduledFuture<?> drainTask;

        int drainLimitPerSecond;
        int drainBurstPerTick;
        long totalDropped;

        ConnectionState(Connection connection, int initialLimit, int initialBurst) {
            this.connection = connection;
            this.drainLimitPerSecond = initialLimit;
            this.drainBurstPerTick = initialBurst;
        }

        boolean isQueueEmpty() {
            return priorityQueue.isEmpty() && normalQueue.isEmpty();
        }

        int queuedTotal() {
            return priorityQueue.size() + normalQueue.size();
        }

        void pruneWindows(long now) {
            window1s.pruneOlderThan(now - ONE_SECOND_NS);
            windowTick.pruneOlderThan(now - ONE_TICK_NS);
        }

        boolean hasQuota(int limitPerSecond, int effectiveTickCap) {
            return window1s.size() < limitPerSecond && windowTick.size() < effectiveTickCap;
        }

        void recordSent(long now) {
            window1s.addLast(now);
            windowTick.addLast(now);
        }

        long computeWaitNanos(long now, int limitPerSecond, int effectiveTickCap) {
            long waitNs = MIN_SCHEDULE_DELAY_NS;
            if (window1s.size() >= limitPerSecond && window1s.size() > 0) {
                long w1 = (window1s.peekFirst() + ONE_SECOND_NS) - now;
                if (w1 > waitNs) {
                    waitNs = w1;
                }
            }
            if (windowTick.size() >= effectiveTickCap && windowTick.size() > 0) {
                long w2 = (windowTick.peekFirst() + ONE_TICK_NS) - now;
                if (w2 > waitNs) {
                    waitNs = w2;
                }
            }
            return Math.max(MIN_SCHEDULE_DELAY_NS, waitNs);
        }

        void cancelDrainTask() {
            if (drainTask != null) {
                drainTask.cancel(false);
                drainTask = null;
            }
        }

        synchronized void clearAll() {
            cancelDrainTask();
            priorityQueue.clear();
            normalQueue.clear();
            window1s.clear();
            windowTick.clear();
        }
    }

    /** 原始 {@code long} 环形时间戳缓冲，避免高频发包场景下的装箱与 GC 抖动。 */
    private static final class LongRing {
        private long[] data;
        private int head;
        private int size;

        LongRing(int initialPowerOfTwo) {
            this.data = new long[initialPowerOfTwo];
        }

        int size() {
            return size;
        }

        long peekFirst() {
            return data[head];
        }

        void addLast(long value) {
            if (size == data.length) {
                grow();
            }
            int tail = (head + size) & (data.length - 1);
            data[tail] = value;
            size++;
        }

        void pruneOlderThan(long cutoffNanos) {
            int mask = data.length - 1;
            while (size > 0 && data[head] <= cutoffNanos) {
                head = (head + 1) & mask;
                size--;
            }
        }

        void clear() {
            head = 0;
            size = 0;
        }

        private void grow() {
            int oldCap = data.length;
            int newCap = oldCap << 1;
            long[] next = new long[newCap];
            int right = oldCap - head;
            System.arraycopy(data, head, next, 0, Math.min(size, right));
            if (size > right) {
                System.arraycopy(data, 0, next, right, size - right);
            }
            data = next;
            head = 0;
        }
    }
}
