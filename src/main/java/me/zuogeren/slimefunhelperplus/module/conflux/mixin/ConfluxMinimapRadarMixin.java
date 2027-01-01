package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.bridge.PlayerView;
import cn.net.rms.confluxmap.mc.ui.GuiDraw;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHooks;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMapOverlayRenderer;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxStateAccess;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在包级私有 {@code MinimapRadarPainter#drawRadar} 的 HEAD 绘制小地图覆盖层（已加载区块边界与旅行标记），
 * 位于地图瓦片与边框之后、雷达点/路径点/玩家箭头之前，复用本帧生效的 {@code blocksPerPixel} 与
 * {@code PlayerView} 视口中心。使用 {@code @Pseudo} + {@code require = 0} 软失败兼容。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(targets = "cn.net.rms.confluxmap.mc.ui.hud.MinimapRadarPainter")
public abstract class ConfluxMinimapRadarMixin {
    @Inject(method = "drawRadar", at = @At("HEAD"), require = 0)
    private void slimefunhelper$drawMinimapOverlay(
            GuiDraw draw,
            float centerX,
            float centerY,
            int size,
            float mapAngle,
            PlayerView player,
            float tickDelta,
            float blocksPerPixel,
            float fadeAlpha,
            CallbackInfo ci) {
        try {
            if (!ConfluxMapHooks.getInstance().isEnabled()) {
                return;
            }
            ConfluxMapOverlayRenderer.drawMinimapOverlay(
                    draw,
                    player,
                    centerX,
                    centerY,
                    size,
                    mapAngle,
                    blocksPerPixel,
                    ConfluxStateAccess.circularMinimap(this),
                    ConfluxStateAccess.minimapRelief(this));
        } catch (Throwable ignored) {
            // 覆盖层自己已经 try/catch 过
        }
    }
}
