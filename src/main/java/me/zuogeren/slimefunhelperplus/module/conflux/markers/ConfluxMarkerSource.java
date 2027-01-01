package me.zuogeren.slimefunhelperplus.module.conflux.markers;

import cn.net.rms.confluxmap.api.EventRegistration;
import cn.net.rms.confluxmap.api.MarkerApi;
import cn.net.rms.confluxmap.api.MarkerApi.ApiMarker;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.SfPointStyle;
import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe;
import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe.CapturedPoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;

/**
 * 将捕获的宿主临时点以拉取式自定义标记（{@link MarkerApi.CustomMarkerProvider}）提供给 conflux 渲染。
 *
 * <p>约束：{@code dimensionId} 须使用完整 {@code namespace:path} 以匹配 conflux 维度过滤；
 * {@code iconItemId} 传 {@code null} 以避免每帧查找物品或构造 {@code ItemStack}；
 * 单次取样按距离截断为最多 {@value #MAX_MARKERS} 个并按远到近排序。
 */
public final class ConfluxMarkerSource implements MarkerApi.CustomMarkerProvider {

    /** 登记用的 ownerId，仅用于日志与去重 */
    private static final String OWNER_ID = "slimefunhelper-plus/markers";

    /** 单次取样上限，避免大量区块标记在渲染期产生过多 UUID 与图标查询开销 */
    private static final int MAX_MARKERS = 400;

    private final WaypointCaptureProbe probe;
    private final EventRegistration registration;
    private volatile boolean warned;
    /** 首次成功产出标记时记录一次条数日志 */
    private boolean reportedCount;

    private ConfluxMarkerSource(MarkerApi markerApi, WaypointCaptureProbe probe) {
        this.probe = probe;
        this.registration = markerApi.registerProvider(OWNER_ID, this);
    }

    /** 创建并注册标记取样源；调用前须确认 {@code ConfluxMapApi} 可用，否则类加载会抛出 {@code NoClassDefFoundError}。 */
    public static ConfluxMarkerSource create(WaypointCaptureProbe probe) throws Exception {
        Class<?> entry = Class.forName("cn.net.rms.confluxmap.api.ConfluxMapApi");
        Optional<?> instance = (Optional<?>) entry.getMethod("instance").invoke(null);
        Object api = instance.orElseThrow(() -> new IllegalStateException("ConfluxMapApi.instance() is empty"));
        MarkerApi markerApi = (MarkerApi) entry.getMethod("markers").invoke(api);
        return new ConfluxMarkerSource(markerApi, probe);
    }

    /** 注销取样源；conflux 会在调用线程上立刻重建一次快照，所以注销后我们的点马上消失 */
    public void close() {
        try {
            registration.close();
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    @Override
    public Collection<ApiMarker> markers() {
        try {
            return build();
        } catch (Throwable e) {
            // 捕获异常并去重记录，避免在 conflux 取样回调中反复抛出
            warnOnce(e);
            return List.of();
        }
    }

    private List<ApiMarker> build() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc == null ? null : mc.level;
        if (level == null) {
            return List.of();
        }
        String dimensionId = level.dimension().identifier().toString();
        LocalPlayer player = mc.player;

        List<CapturedPoint> visible = new ArrayList<>();
        for (CapturedPoint point : probe.capture()) {
            if (point.dimension() == null) {
                continue;
            }
            // conflux 自己也按字符串全等过滤维度；这里先滤是为了别把别的维度的点算进上限
            if (!dimensionId.equals(point.dimension().identifier().toString())) {
                continue;
            }
            visible.add(point);
        }
        if (visible.isEmpty()) {
            return List.of();
        }
        if (visible.size() > MAX_MARKERS) {
            visible.sort(Comparator.comparingDouble(point -> SfPointStyle.distanceSquared(point, player)));
            visible = new ArrayList<>(visible.subList(0, MAX_MARKERS));
        }
        // priority 相同的时候 conflux 按列表顺序画；把远的排前面，近的压在上面
        visible.sort(Comparator.comparingDouble((CapturedPoint point) -> SfPointStyle.distanceSquared(point, player))
                .reversed());

        List<ApiMarker> markers = new ArrayList<>(visible.size());
        for (CapturedPoint point : visible) {
            markers.add(toMarker(point, dimensionId));
        }
        if (!reportedCount) {
            reportedCount = true;
            Debug.getLogger()
                    .info("[ConfluxMapHelper] conflux markers: {} points in " + dimensionId, markers.size());
        }
        return markers;
    }

    private static ApiMarker toMarker(CapturedPoint point, String dimensionId) {
        double scale = SfPointStyle.coordinateScale(point);
        return new ApiMarker(
                "sfh:" + point.uid(),
                dimensionId,
                point.x() / scale,
                point.y(),
                point.z() / scale,
                SfPointStyle.label(point),
                SfPointStyle.color(point.color()),
                null,
                true,
                true,
                0);
    }

    private void warnOnce(Throwable e) {
        if (warned) {
            return;
        }
        warned = true;
        Debug.getLogger().warn("[ConfluxMapHelper] building conflux markers failed; only the first failure is logged", e);
    }
}
