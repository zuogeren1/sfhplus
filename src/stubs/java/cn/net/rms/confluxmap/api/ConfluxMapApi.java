package cn.net.rms.confluxmap.api;

import java.util.Optional;

/**
 * conflux-map 插件 API 入口（编译期桩，不参与打包；真实类位于内嵌 {@code api} jar）。
 * 仅声明本插件使用的最小签名（0.1.16+）。
 */
public interface ConfluxMapApi {
    static Optional<ConfluxMapApi> instance() {
        return Optional.empty();
    }

    WaypointApi waypoints();

    /** 获取拉取式自定义标记入口。 */
    MarkerApi markers();
}
