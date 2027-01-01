package me.zuogeren.slimefunhelperplus.module.conflux.probe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.survival.XaeroHelper;
import me.matl114.hooks.XaeroHooks;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypoint;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypointAccess;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypointFactory;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * 通过反射替换 {@code XaeroHooks#minimap}，拦截宿主各模块（StructureLabel / SearchLabel /
 * FeatureLabel / EntityLog / Warps）经 {@link IXWaypointFactory} 与 {@link IXWaypointAccess}
 * 提交的路径点，为日志汇总、conflux 标记与路径点写入提供统一数据源，且无需修改宿主代码。
 *
 * <p>停用时还原原 {@code XaeroHooks#minimap} 并清理宿主中属于本探针的绑定；开启期间若存在真 Xaero
 * 小地图，临时路径点将由本探针接管并记录警告日志。
 */
public final class WaypointCaptureProbe {

    /** 汇总节奏：200 tick（10 秒）一行，够密也不会刷屏 */
    private static final int LOG_INTERVAL_TICKS = 200;

    /** 汇总里最多列几个样本 */
    private static final int MAX_SAMPLES = 6;

    private final Object lock = new Object();

    /** 当前活着的点。用 identity 语义：宿主传进来的是同一批对象引用 */
    private final Map<IXWaypoint, Boolean> live = new IdentityHashMap<>();

    /** 顺序视图，供 {@link IXWaypointAccess#get(int)} / {@code remove(int)} 使用 */
    private final List<IXWaypoint> order = new ArrayList<>();

    private final ProbeAccess access = new ProbeAccess();

    private long created;
    private long added;
    private long removed;
    private long updated;
    private long refreshes;
    private long ticks;
    private long lastLoggedTick = -LOG_INTERVAL_TICKS;

    private boolean installed;
    private boolean installFailed;
    private Field minimapField;
    private Object originalHooks;

    /**
     * 将 {@code XaeroHooks#minimap} 替换为捕获桩（幂等；反射失败时仅记录一次并停止重试）。
     * 若真实 Xaero 小地图已启用，接管时记录警告日志。
     */
    public boolean install() {
        if (installed) {
            return true;
        }
        if (installFailed) {
            // 失败一次后停止每 tick 重试，避免刷屏
            return false;
        }
        try {
            XaeroHooks hooks = XaeroHooks.getInstance();
            // 必须在替换前检查真实 Xaero 小地图是否已启用
            boolean realMinimap = hooks.isXaeroMiniMapEnable();
            Field field = XaeroHooks.class.getDeclaredField("minimap");
            field.setAccessible(true);
            Object original = field.get(hooks);
            field.set(hooks, new ProbeMiniMapHooks(this));
            this.minimapField = field;
            this.originalHooks = original;
            this.installed = true;
            if (realMinimap) {
                Debug.getLogger().warn("[ConfluxMapHelper] xaero waypoint probe took over a LIVE xaero minimap:"
                        + " while this flag is on, SFH's temporary waypoints go to the probe instead of xaero");
            }
            Debug.getLogger().info("[ConfluxMapHelper] xaero waypoint probe installed: XaeroHooks#minimap now returns the capture factory");
            return true;
        } catch (Throwable e) {
            installFailed = true;
            Debug.getLogger().warn("[ConfluxMapHelper] xaero waypoint probe could not install; nothing was replaced", e);
            return false;
        }
    }

    /** 还原替换前的 hooks 实例并清空已捕获的点。 */
    public void uninstall() {
        // 关闭后重置失败标记，允许下次重新尝试安装
        installFailed = false;
        if (!installed) {
            return;
        }
        installed = false;
        try {
            if (minimapField != null) {
                minimapField.set(XaeroHooks.getInstance(), originalHooks);
            }
        } catch (Throwable e) {
            Debug.getLogger().warn("[ConfluxMapHelper] xaero waypoint probe could not restore XaeroHooks#minimap", e);
        }
        minimapField = null;
        originalHooks = null;
        purgeHostBindings();
        synchronized (lock) {
            live.clear();
            order.clear();
        }
        Debug.getLogger().info("[ConfluxMapHelper] xaero waypoint probe removed");
    }

    /**
     * 移除宿主 {@code XaeroHelper#submittedWaypoints}、{@code travelPoint} 与 {@code access} 中属于
     * 本探针的对象，保留原有真 Xaero 绑定，避免还原后 {@code WaypointWrapper.unwrap} 抛出
     * {@code ClassCastException}。
     */
    private void purgeHostBindings() {
        try {
            XaeroHelper helper = XaeroHelper.INSTANCE;
            if (helper == null) {
                return;
            }
            Field bindings = XaeroHelper.class.getDeclaredField("submittedWaypoints");
            bindings.setAccessible(true);
            if (bindings.get(helper) instanceof List<?> list) {
                list.removeIf(this::isOwnBinding);
            }
            Field travel = XaeroHelper.class.getDeclaredField("travelPoint");
            travel.setAccessible(true);
            if (travel.get(helper) instanceof IXWaypoint waypoint && waypoint instanceof ProbeWaypoint) {
                travel.set(helper, null);
            }
            Field accessField = XaeroHelper.class.getDeclaredField("access");
            accessField.setAccessible(true);
            if (accessField.get(helper) == access) {
                accessField.set(helper, null);
            }
        } catch (Throwable e) {
            Debug.getLogger().warn("[ConfluxMapHelper] xaero waypoint probe could not purge the host waypoint bindings", e);
        }
    }

    /** {@code WaypointBinding} 是宿主里的 record，取值器叫 {@code waypoint()}；跨包只能反射读 */
    private boolean isOwnBinding(Object binding) {
        try {
            Method accessor = binding.getClass().getDeclaredMethod("waypoint");
            accessor.setAccessible(true);
            return accessor.invoke(binding) instanceof ProbeWaypoint;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 返回当前存活捕获点的不可变值快照，隔离宿主 {@link IXWaypoint} 接口与渲染侧。 */
    public List<CapturedPoint> capture() {
        synchronized (lock) {
            List<CapturedPoint> points = new ArrayList<>(order.size());
            for (IXWaypoint waypoint : order) {
                if (waypoint instanceof ProbeWaypoint point) {
                    points.add(new CapturedPoint(
                            point.uid(),
                            point.dimension(),
                            point.getX(),
                            point.getY(),
                            point.getZ(),
                            point.getName(),
                            point.getInitials(),
                            point.getColor(),
                            point.preScaled(),
                            point.coordinateScale()));
                }
            }
            return points;
        }
    }

    /** 一个捕获到的点的值视图（见 {@link #capture()}） */
    public record CapturedPoint(
            long uid,
            ResourceKey<Level> dimension,
            double x,
            double y,
            double z,
            String name,
            String initials,
            int color,
            boolean preScaled,
            double coordinateScale) {}

    /** 每客户端 tick 调用；{@code verbose} 为 {@code true} 时按 {@value #LOG_INTERVAL_TICKS} tick 输出汇总日志。 */
    public void tick(boolean verbose) {
        if (!installed) {
            return;
        }
        long current;
        synchronized (lock) {
            current = ++ticks;
        }
        if (!verbose || current - lastLoggedTick < LOG_INTERVAL_TICKS) {
            return;
        }
        lastLoggedTick = current;
        logSummary(current);
    }

    private void logSummary(long currentTick) {
        List<IXWaypoint> snapshot;
        long createdNow;
        long addedNow;
        long removedNow;
        long updatedNow;
        long refreshNow;
        synchronized (lock) {
            snapshot = new ArrayList<>(order);
            createdNow = created;
            addedNow = added;
            removedNow = removed;
            updatedNow = updated;
            refreshNow = refreshes;
        }
        Map<String, Integer> kinds = new LinkedHashMap<>();
        for (IXWaypoint waypoint : snapshot) {
            kinds.merge(classify(waypoint.getName()), 1, Integer::sum);
        }
        Debug.getLogger()
                .info("[ConfluxMapHelper] waypoint probe t={} live={} created={} added={} removed={} updated={} refresh={} kinds={}",
                        currentTick, snapshot.size(), createdNow, addedNow, removedNow, updatedNow, refreshNow, kinds);
        Debug.getLogger().info("[ConfluxMapHelper] waypoint probe host: " + hostState());
        int shown = Math.min(snapshot.size(), MAX_SAMPLES);
        for (int i = 0; i < shown; ++i) {
            Debug.getLogger().info("[ConfluxMapHelper]   probe#" + (i + 1) + " " + describe(snapshot.get(i)));
        }
    }

    /** 采集宿主 {@code XaeroHelper} 与各点源模块的绑定及启用状态，用于汇总日志排查。 */
    private String hostState() {
        boolean helperPresent = false;
        boolean accessAttached = false;
        int hostBindings = -1;
        try {
            XaeroHelper helper = XaeroHelper.INSTANCE;
            helperPresent = helper != null;
            if (helper != null) {
                Field accessField = XaeroHelper.class.getDeclaredField("access");
                accessField.setAccessible(true);
                accessAttached = accessField.get(helper) == access;
                Field bindingsField = XaeroHelper.class.getDeclaredField("submittedWaypoints");
                bindingsField.setAccessible(true);
                if (bindingsField.get(helper) instanceof Collection<?> collection) {
                    hostBindings = collection.size();
                }
            }
        } catch (Throwable e) {
            return "unreadable: " + e;
        }
        return "helper=" + helperPresent + " accessAttached=" + accessAttached
                + " hostBindings=" + hostBindings + " modules=" + moduleStates();
    }

    /** 各点源模块自己的开关状态 */
    private static String moduleStates() {
        StringBuilder text = new StringBuilder("{");
        for (int i = 0; i < MODULE_HANDLES.length; ++i) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(MODULE_HANDLES[i][2]).append('=').append(moduleState(MODULE_HANDLES[i][0], MODULE_HANDLES[i][1]));
        }
        return text.append('}').toString();
    }

    private static String moduleState(String ownerName, String fieldName) {
        try {
            Field field = Class.forName(ownerName).getDeclaredField(fieldName);
            field.setAccessible(true);
            Object value = field.get(null);
            if (value == null) {
                return "absent";
            }
            return value instanceof BaseModule module ? String.valueOf(module.isActive()) : "?";
        } catch (Throwable e) {
            return "unknown";
        }
    }

    /** 各点源模块的持有位置：{@code 类名, 静态字段, 展示名} */
    private static final String[][] MODULE_HANDLES = {
        {"me.matl114.hacks.SurvivalTasks", "structureLabel", "StructureLabel"},
        {"me.matl114.hacks.SurvivalTasks", "searchLabel", "SearchLabel"},
        {"me.matl114.hacks.SurvivalTasks", "featureLabel", "FeatureLabel"},
        {"me.matl114.hacks.RenderTasks", "entityLog", "EntityLog"},
        {"me.matl114.hacks.ExtraTasks", "warps", "Warps"},
    };

    private static String describe(IXWaypoint waypoint) {
        String name = waypoint.getName();
        if (name != null) {
            // 多行名字（SearchLabel）压成一行，日志才读得懂
            name = name.replace("\r", "").replace("\n", " | ");
        }
        return "name=\"" + name + "\""
                + " xyz=(" + waypoint.getX() + "," + waypoint.getY() + "," + waypoint.getZ() + ")"
                + " color=" + waypoint.getColor()
                + " purpose=" + waypoint.getPurpose()
                + " temp=" + waypoint.isTemp()
                + " initials=\"" + waypoint.getInitials() + "\"";
    }

    /**
     * 根据名称前缀推断点来源模块（{@link IXWaypointAccess#add} 不携带 owner 信息，故按命名约定分类；
     * 未匹配前缀归为 {@code other}）。
     */
    static String classify(String name) {
        if (name == null) {
            return "unknown";
        }
        if (name.startsWith("$")) {
            return "Warps";
        }
        if (name.startsWith("[SFH] Faraway:")) {
            return "EntityLog/Faraway";
        }
        if (name.startsWith("[SFH] ReLogin:")) {
            return "EntityLog/ReLogin";
        }
        if (name.startsWith("[SFH] Log:")) {
            return "EntityLog/Log";
        }
        if (name.startsWith("[SFH] Travel")) {
            return "XaeroHelper/Travel";
        }
        if (name.startsWith("Label:")) {
            return "SearchLabel";
        }
        if (name.startsWith("Dungeon")) {
            return "FeatureLabel/Dungeon";
        }
        if (name.startsWith("Ancient City")) {
            return "StructureLabel/AC";
        }
        if (name.startsWith("Trial Chambers")) {
            return "StructureLabel/TC";
        }
        if (name.startsWith("Desert Pyramid")) {
            return "StructureLabel/DP";
        }
        if (name.startsWith("Ruined Portal")) {
            return "StructureLabel/RP";
        }
        if (name.startsWith("End City") || name.startsWith("Elytra End City")) {
            return "StructureLabel/EndCity";
        }
        return "other";
    }

    /**
     * 判断该来源提交坐标前是否已乘以 {@code dimensionType().coordinateScale()}。
     * StructureLabel / SearchLabel / Warps 已预乘，EntityLog / FeatureLabel / Travel 及未知来源未预乘。
     */
    static boolean isPreScaled(String name) {
        String kind = classify(name);
        return kind.startsWith("StructureLabel") || "SearchLabel".equals(kind) || "Warps".equals(kind);
    }

    private void onAdd(IXWaypoint waypoint) {
        if (waypoint == null) {
            return;
        }
        synchronized (lock) {
            if (live.put(waypoint, Boolean.TRUE) == null) {
                order.add(waypoint);
            }
            ++added;
        }
    }

    private void onRemove(IXWaypoint waypoint) {
        if (waypoint == null) {
            return;
        }
        synchronized (lock) {
            if (live.remove(waypoint) != null) {
                order.remove(waypoint);
                ++removed;
            }
        }
    }

    private void onUpdate() {
        synchronized (lock) {
            ++updated;
        }
    }

    private void onRefresh() {
        synchronized (lock) {
            ++refreshes;
        }
    }

    /** 装给 {@code XaeroHooks} 的桩：只要「说自己在」+ 交出工厂，宿主其余分支就会走我们的实现 */
    static final class ProbeMiniMapHooks extends XaeroHooks.XaeroMiniMapHooks {
        private final WaypointCaptureProbe probe;

        ProbeMiniMapHooks(WaypointCaptureProbe probe) {
            this.probe = probe;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public IXWaypointFactory getWaypointFactory() {
            return probe.access.factory;
        }
    }

    /** 工厂：宿主每次 {@code createWaypoint} 都落到这里 */
    final class ProbeFactory implements IXWaypointFactory {
        @Override
        public IXWaypoint createWaypoint(
                int x, int y, int z, String name, String initials, int color, int type, boolean temp, boolean yIncluded) {
            long uid;
            synchronized (lock) {
                uid = ++created;
            }
            Level level = Minecraft.getInstance().level;
            return new ProbeWaypoint(
                    level == null ? null : level.dimension(),
                    uid,
                    isPreScaled(name),
                    level == null ? 1.0 : level.dimensionType().coordinateScale(),
                    x,
                    y,
                    z,
                    name,
                    initials,
                    color,
                    type,
                    temp,
                    yIncluded);
        }

        @Override
        public IXWaypointAccess getCurrentWaypointSet() {
            Minecraft mc = Minecraft.getInstance();
            return mc == null || mc.level == null ? null : access;
        }

        @Override
        public ResourceKey<Level> getCurrentWorld() {
            Minecraft mc = Minecraft.getInstance();
            return mc == null || mc.level == null ? null : mc.level.dimension();
        }
    }

    /** 内存态 {@link IXWaypointAccess} 实现，接收宿主对路径点的增删改与刷新通知。 */
    final class ProbeAccess implements IXWaypointAccess {
        final ProbeFactory factory = new ProbeFactory();

        @Override
        public String getName() {
            return "sfh-waypoint-probe";
        }

        @Override
        public void addTo(List<IXWaypoint> collector) {
            synchronized (lock) {
                collector.addAll(order);
            }
        }

        @Override
        public void add(IXWaypoint waypoint, boolean front) {
            if (front) {
                synchronized (lock) {
                    if (live.put(waypoint, Boolean.TRUE) == null) {
                        order.add(0, waypoint);
                    }
                    ++added;
                }
                return;
            }
            add(waypoint);
        }

        @Override
        public void add(IXWaypoint waypoint) {
            onAdd(waypoint);
        }

        @Override
        public void addAll(Collection<IXWaypoint> waypoints, boolean front) {
            if (waypoints == null) {
                return;
            }
            for (IXWaypoint waypoint : waypoints) {
                add(waypoint, front);
            }
        }

        @Override
        public void addAll(Collection<IXWaypoint> waypoints) {
            addAll(waypoints, false);
        }

        @Override
        public void remove(IXWaypoint waypoint) {
            onRemove(waypoint);
        }

        @Override
        public IXWaypoint remove(int slot) {
            IXWaypoint removedOne;
            synchronized (lock) {
                if (slot < 0 || slot >= order.size()) {
                    return null;
                }
                removedOne = order.remove(slot);
                live.remove(removedOne);
                ++removed;
            }
            return removedOne;
        }

        @Override
        public void removeAll(Collection<IXWaypoint> waypoints) {
            if (waypoints == null) {
                return;
            }
            for (IXWaypoint waypoint : waypoints) {
                onRemove(waypoint);
            }
        }

        @Override
        public void removeIf(Predicate<IXWaypoint> predicate) {
            if (predicate == null) {
                return;
            }
            List<IXWaypoint> matched = new ArrayList<>();
            synchronized (lock) {
                for (IXWaypoint waypoint : order) {
                    if (predicate.test(waypoint)) {
                        matched.add(waypoint);
                    }
                }
            }
            for (IXWaypoint waypoint : matched) {
                onRemove(waypoint);
            }
        }

        @Override
        public void clear() {
            synchronized (lock) {
                removed += order.size();
                order.clear();
                live.clear();
            }
        }

        @Override
        public boolean isEmpty() {
            synchronized (lock) {
                return order.isEmpty();
            }
        }

        @Override
        public int size() {
            synchronized (lock) {
                return order.size();
            }
        }

        @Override
        public void update(IXWaypoint waypoint, Consumer<IXWaypoint> updater) {
            if (waypoint == null || updater == null) {
                return;
            }
            updater.accept(waypoint);
            onUpdate();
        }

        @Override
        public IXWaypoint get(int slot) {
            synchronized (lock) {
                return slot < 0 || slot >= order.size() ? null : order.get(slot);
            }
        }

        @Override
        public IXWaypoint set(int slot, IXWaypoint waypoint) {
            synchronized (lock) {
                if (slot < 0 || slot >= order.size()) {
                    return null;
                }
                IXWaypoint previous = order.set(slot, waypoint);
                live.remove(previous);
                live.put(waypoint, Boolean.TRUE);
                return previous;
            }
        }

        @Override
        public void requestRefresh() {
            onRefresh();
        }
    }

    /** 内存态 {@link IXWaypoint} 实现。 */
    static final class ProbeWaypoint implements IXWaypoint {
        /** 创建时刻所在维度（{@link IXWaypoint} 不携带维度信息，需在创建时记录以供 conflux 过滤） */
        private final ResourceKey<Level> dimension;
        /** 进程内单调自增的稳定标识，用作 conflux 标记 id（不受后续改名或移动影响） */
        private final long uid;
        /** 提交前是否已被宿主乘以 {@link #coordinateScale}，创建时判定以便渲染侧按需还原 */
        private final boolean preScaled;
        /** 建点时的 {@code coordinateScale}（主世界/末地 1.0，下界 8.0） */
        private final double coordinateScale;
        private int x;
        private int y;
        private int z;
        private String name;
        private final String initials;
        private int color;
        private int purpose;
        private final boolean temp;
        private final boolean yIncluded;
        private final long createdAt = System.currentTimeMillis();

        ProbeWaypoint(
                ResourceKey<Level> dimension,
                long uid,
                boolean preScaled,
                double coordinateScale,
                int x,
                int y,
                int z,
                String name,
                String initials,
                int color,
                int purpose,
                boolean temp,
                boolean yIncluded) {
            this.dimension = dimension;
            this.uid = uid;
            this.preScaled = preScaled;
            this.coordinateScale = coordinateScale;
            this.x = x;
            this.y = y;
            this.z = z;
            this.name = name;
            this.initials = initials;
            this.color = color;
            this.purpose = purpose;
            this.temp = temp;
            this.yIncluded = yIncluded;
        }

        @Override
        public int getX() {
            return x;
        }

        @Override
        public int getY() {
            return y;
        }

        @Override
        public int getZ() {
            return z;
        }

        @Override
        public void setX(int x) {
            this.x = x;
        }

        @Override
        public void setY(int y) {
            this.y = y;
        }

        @Override
        public void setZ(int z) {
            this.z = z;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void setName(String name) {
            this.name = name;
        }

        @Override
        public String getInitials() {
            return initials;
        }

        @Override
        public int getColor() {
            return color;
        }

        @Override
        public void setColor(int color) {
            this.color = color;
        }

        @Override
        public int getPurpose() {
            return purpose;
        }

        @Override
        public void setPurpose(int purpose) {
            this.purpose = purpose;
        }

        @Override
        public boolean isTemp() {
            return temp;
        }

        @Override
        public boolean isYInclude() {
            return yIncluded;
        }

        @Override
        public long getCreatedAt() {
            return createdAt;
        }

        /** conflux 标记要的维度；建点时不在世界则为 {@code null} */
        ResourceKey<Level> dimension() {
            return dimension;
        }

        /** 返回稳定标识（用作 conflux 标记 id）。 */
        long uid() {
            return uid;
        }

        boolean preScaled() {
            return preScaled;
        }

        double coordinateScale() {
            return coordinateScale;
        }
    }
}
