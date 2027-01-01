package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.core.predict.StructureIndex;
import cn.net.rms.confluxmap.core.waypoint.WaypointRenderEntry;
import cn.net.rms.confluxmap.mc.ui.GuiDraw;
import cn.net.rms.confluxmap.mc.ui.screen.FullscreenMapLocationMenu;
import java.util.List;
import java.util.UUID;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHooks;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMapOverlayRenderer;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuRowHost;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxStateAccess;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 注入包级私有控制器 {@code MapLocationMenuController}（使用 {@code @Pseudo} + 字符串目标与
 * {@code require = 0}，避免目标类缺失或结构变化导致 Mixin 应用失败）。
 *
 * <p>{@code drawLocationMenu} HEAD 绘制全屏覆盖层（位于地图之上、菜单面板之下）；
 * {@code locationMenuButtonSpecs} RETURN 通过 {@link ConfluxMenuRowHost} 追加插件按钮条目，
 * 分别以完整描述符兼容 0.1.16（4 参）与 0.1.18+（5 参，含 {@code StructureIndex$Marker}）。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(targets = "cn.net.rms.confluxmap.mc.ui.screen.MapLocationMenuController")
public abstract class ConfluxMenuControllerMixin {
    @Inject(method = "drawLocationMenu", at = @At("HEAD"), require = 0)
    private void slimefunhelper$drawMapOverlay(GuiDraw draw, CallbackInfo ci) {
        try {
            if (!ConfluxMapHooks.getInstance().isEnabled()) {
                return;
            }
            ConfluxMapOverlayRenderer.drawFullscreenOverlay(ConfluxStateAccess.screenOf(this), draw);
        } catch (Throwable ignored) {
            // 覆盖层内部已兜底；此处防止极端异常影响原生绘制
        }
    }

    /** 兼容 0.1.16 的 4 参 {@code locationMenuButtonSpecs}。 */
    @SuppressWarnings("rawtypes")
    @Inject(
            method =
                    "locationMenuButtonSpecs(Lcn/net/rms/confluxmap/mc/ui/screen/FullscreenMapLocationMenu$Target;Lcn/net/rms/confluxmap/core/waypoint/WaypointRenderEntry;Ljava/util/UUID;Z)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0)
    private void slimefunhelper$appendMenuRows(
            FullscreenMapLocationMenu.Target target,
            WaypointRenderEntry waypoint,
            UUID playerId,
            boolean deletePending,
            CallbackInfoReturnable<List> cir) {
        slimefunhelper$appendOurRows(cir);
    }

    /** 兼容 0.1.18+ 附加 {@code StructureIndex$Marker} 的 5 参 {@code locationMenuButtonSpecs}。 */
    @SuppressWarnings("rawtypes")
    @Inject(
            method =
                    "locationMenuButtonSpecs(Lcn/net/rms/confluxmap/mc/ui/screen/FullscreenMapLocationMenu$Target;Lcn/net/rms/confluxmap/core/waypoint/WaypointRenderEntry;Ljava/util/UUID;ZLcn/net/rms/confluxmap/core/predict/StructureIndex$Marker;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0)
    private void slimefunhelper$appendMenuRowsStructureAware(
            FullscreenMapLocationMenu.Target target,
            WaypointRenderEntry waypoint,
            UUID playerId,
            boolean deletePending,
            StructureIndex.Marker structure,
            CallbackInfoReturnable<List> cir) {
        slimefunhelper$appendOurRows(cir);
    }

    /** 两套签名共用的追加转发逻辑。 */
    @Unique
    @SuppressWarnings("rawtypes")
    private void slimefunhelper$appendOurRows(CallbackInfoReturnable<List> cir) {
        try {
            if (!ConfluxMapHooks.getInstance().isEnabled() || cir == null) {
                return;
            }
            List specs = cir.getReturnValue();
            if (specs == null || specs.isEmpty()) {
                return;
            }
            if (ConfluxStateAccess.screenOf(this) instanceof ConfluxMenuRowHost host) {
                host.slimefunhelper$appendMenuRows(specs, specs.size());
            }
        } catch (Throwable ignored) {
            // 追加失败仅不显示插件行，不影响原生菜单
        }
    }
}
