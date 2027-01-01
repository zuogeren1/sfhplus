package cn.net.rms.confluxmap.api;

import java.util.Collection;
import java.util.List;

/**
 * conflux-map 拉取式自定义标记 API（编译期桩，不参与打包；真实类位于内嵌 {@code api} jar，0.1.16+）。
 */
public interface MarkerApi {

    /** 注册自定义标记取样源；注销请调用返回的 {@link EventRegistration#close()}。 */
    EventRegistration registerProvider(String ownerId, CustomMarkerProvider provider);

    /** 返回当前合并后的只读标记快照。 */
    List<ApiMarker> markers();

    /** 自定义标记值对象（{@code dimensionId} 采用 {@code namespace:path} 格式，{@code id} 用于派生稳定 UUID）。 */
    record ApiMarker(
            String id,
            String dimensionId,
            double x,
            double y,
            double z,
            String label,
            int colorArgb,
            String iconItemId,
            boolean showOnMinimap,
            boolean showOnFullscreen,
            int priority) {}

    /** 自定义标记取样源接口。 */
    interface CustomMarkerProvider {
        Collection<ApiMarker> markers();
    }
}
