package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.core.predict.StructureIndex;
import cn.net.rms.confluxmap.mc.ui.GuiDraw;
import cn.net.rms.confluxmap.mc.ui.StructureMarkerRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.lang.reflect.Method;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHooks;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxCompletedStructures;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 为已标记「已完成」的 Conflux 种子预测结构标点叠加绘制红色斜叉（X）。
 *
 * <p>同时挂 0.1.20+ 的 10 参 {@code draw} 与 0.1.17/0.1.18 的 5 参 {@code draw}（均 {@code require = 0}）：
 * 0.1.20+ 中 5 参会委托到 10 参，因此在 10 参存在时跳过 5 参注入，避免同一标点叠加绘制两次。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(StructureMarkerRenderer.class)
public abstract class ConfluxStructureMarkerMixin {
    @Unique
    private static final int slimefunhelper$CROSS_OUTLINE_COLOR = 0xE6101010;

    @Unique
    private static final int slimefunhelper$CROSS_COLOR = 0xFFFF3B30;

    @Unique
    private static boolean slimefunhelper$tenArgProbed;

    @Unique
    private static boolean slimefunhelper$hasTenArg;

    @Inject(
            method =
                    "draw(Lcn/net/rms/confluxmap/mc/ui/GuiDraw;Lcn/net/rms/confluxmap/core/predict/StructureIndex$Marker;FFZFZIII)V",
            at = @At("RETURN"),
            require = 0)
    private static void slimefunhelper$onDrawTenArg(
            GuiDraw draw,
            StructureIndex.Marker marker,
            float screenX,
            float screenY,
            boolean hovered,
            float size,
            boolean borderEnabled,
            int borderThickness,
            int candidateBorderColor,
            int verifiedBorderColor,
            CallbackInfo ci) {
        slimefunhelper$drawCompletedIfNeeded(draw, marker, screenX, screenY, size);
    }

    @Inject(
            method =
                    "draw(Lcn/net/rms/confluxmap/mc/ui/GuiDraw;Lcn/net/rms/confluxmap/core/predict/StructureIndex$Marker;FFZ)V",
            at = @At("RETURN"),
            require = 0)
    private static void slimefunhelper$onDrawFiveArg(
            GuiDraw draw,
            StructureIndex.Marker marker,
            float screenX,
            float screenY,
            boolean hovered,
            CallbackInfo ci) {
        if (slimefunhelper$hasTenArgDraw()) {
            return;
        }
        slimefunhelper$drawCompletedIfNeeded(draw, marker, screenX, screenY, hovered ? 20.0F : 18.0F);
    }

    @Unique
    private static boolean slimefunhelper$hasTenArgDraw() {
        if (!slimefunhelper$tenArgProbed) {
            boolean found = false;
            try {
                for (Method method : StructureMarkerRenderer.class.getDeclaredMethods()) {
                    if ("draw".equals(method.getName()) && method.getParameterCount() == 10) {
                        found = true;
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
            slimefunhelper$hasTenArg = found;
            slimefunhelper$tenArgProbed = true;
        }
        return slimefunhelper$hasTenArg;
    }

    @Unique
    private static void slimefunhelper$drawCompletedIfNeeded(
            GuiDraw draw, StructureIndex.Marker marker, float screenX, float screenY, float size) {
        try {
            if (draw == null || marker == null || marker.type() == null) {
                return;
            }
            if (!ConfluxMapHooks.getInstance().isEnabled()) {
                return;
            }
            if (!ConfluxCompletedStructures.isCompletedInCurrentScreen(
                    marker.type().id(), marker.blockX(), marker.blockZ())) {
                return;
            }
            PoseStack pose = draw.matrices();
            if (pose == null) {
                return;
            }
            float clampedSize = Math.max(8.0F, size);
            float halfLen = clampedSize * 0.42F;
            float halfThick = Math.max(1.0F, clampedSize * 0.075F);
            float outlinePad = Math.max(0.75F, clampedSize * 0.04F);

            pose.pushPose();
            try {
                pose.translate(screenX, screenY, 0.0F);

                // 先画两道暗色描边，再画红色主笔画，保证交叉中心无断缝且在亮/暗图标上都清晰
                pose.pushPose();
                pose.last().rotate(Axis.ZP.rotationDegrees(45.0F));
                draw.fillRect(
                        -(halfLen + outlinePad),
                        -(halfThick + outlinePad),
                        halfLen + outlinePad,
                        halfThick + outlinePad,
                        slimefunhelper$CROSS_OUTLINE_COLOR);
                pose.last().rotate(Axis.ZP.rotationDegrees(90.0F));
                draw.fillRect(
                        -(halfLen + outlinePad),
                        -(halfThick + outlinePad),
                        halfLen + outlinePad,
                        halfThick + outlinePad,
                        slimefunhelper$CROSS_OUTLINE_COLOR);
                pose.popPose();

                pose.pushPose();
                pose.last().rotate(Axis.ZP.rotationDegrees(45.0F));
                draw.fillRect(-halfLen, -halfThick, halfLen, halfThick, slimefunhelper$CROSS_COLOR);
                pose.last().rotate(Axis.ZP.rotationDegrees(90.0F));
                draw.fillRect(-halfLen, -halfThick, halfLen, halfThick, slimefunhelper$CROSS_COLOR);
                pose.popPose();
            } finally {
                pose.popPose();
            }
        } catch (Throwable ignored) {
        }
    }
}
