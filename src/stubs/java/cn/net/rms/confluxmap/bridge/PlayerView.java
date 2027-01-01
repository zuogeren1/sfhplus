package cn.net.rms.confluxmap.bridge;

import cn.net.rms.confluxmap.core.model.DimensionId;

/**
 * conflux-map 地图渲染帧的观察者视口状态（编译期桩，不参与打包；0.1.16+），小地图覆盖层以 {@code x/z} 为投影中心。
 */
public record PlayerView(double x, double y, double z, double eyeY, float yawDegrees, DimensionId dimension) {}
