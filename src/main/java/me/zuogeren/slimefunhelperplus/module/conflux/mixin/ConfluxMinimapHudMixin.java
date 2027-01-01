package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.mc.ui.hud.MinimapHudRenderer;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHooks;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMinimapZoom;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * HUD 小地图缩放覆盖：在 {@code MinimapHudRenderer#render} 读取静态缩放表 {@code BLOCKS_PER_PIXEL}
 * 处（{@code @ModifyExpressionValue}，{@code require = 0}）统一替换为自定义缩放表，使瓦片、标点、
 * 雷达与覆盖层保持同一缩放比例；配置为 0 时直接返回原数组引用。
 *
 * <p>私有成员通过反射访问而不使用 {@code @Shadow}，目标结构变动时静默降级而不影响启动。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(MinimapHudRenderer.class)
public abstract class ConfluxMinimapHudMixin {
    /** 反射句柄是否已经探测过（失败也只探测一次，避免每帧都抛 NoSuchFieldException） */
    @Unique
    private static volatile boolean slimefunhelper$minimapProbed;

    @Unique
    private static Field slimefunhelper$configField;

    @Unique
    private static Field slimefunhelper$zoomIndexField;

    /** 异常只记一次日志，避免每帧刷屏 */
    @Unique
    private static final AtomicBoolean slimefunhelper$minimapWarned = new AtomicBoolean();

    @Unique
    private static void slimefunhelper$warnOnce(String stage, Throwable e) {
        if (slimefunhelper$minimapWarned.compareAndSet(false, true)) {
            Debug.getLogger()
                    .warn("ConfluxMapHelper failed to " + stage
                            + ", the minimap zoom override is disabled until restart", e);
        }
    }

    /** 一次性反射获取 {@code MinimapHudRenderer#config} 与 {@code ConfluxConfig#minimapZoomIndex} 字段句柄。 */
    @Unique
    private static void slimefunhelper$probeOnce() {
        if (slimefunhelper$minimapProbed) {
            return;
        }
        slimefunhelper$minimapProbed = true;
        try {
            Field config = MinimapHudRenderer.class.getDeclaredField("config");
            config.setAccessible(true);
            slimefunhelper$configField = config;
            slimefunhelper$zoomIndexField = config.getType().getField("minimapZoomIndex");
        } catch (Throwable e) {
            slimefunhelper$warnOnce("probe the conflux minimap renderer", e);
        }
    }

    /** 这一帧的 {@code MinimapHudRenderer#config}；拿不到返回 null（调用方直接跳过） */
    @Unique
    private Object slimefunhelper$minimapConfig() {
        try {
            Field field = slimefunhelper$configField;
            return field == null ? null : field.get(this);
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 替换每帧读取的 {@code BLOCKS_PER_PIXEL} 数组（带完整描述符与 {@code remap = false}，
     * 仅作用于 conflux 目标类，不匹配时静默跳过）。
     */
    @ModifyExpressionValue(
            method = "render(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lcn/net/rms/confluxmap/mc/ui/hud/MinimapHudRenderer;BLOCKS_PER_PIXEL:[F",
                    opcode = Opcodes.GETSTATIC),
            require = 0,
            remap = false)
    private float[] slimefunhelper$overrideBlocksPerPixel(float[] original) {
        try {
            if (!ConfluxMapHooks.getInstance().isEnabled()) {
                return original;
            }
            slimefunhelper$probeOnce();
            return ConfluxMinimapZoom.substitute(original, slimefunhelper$confluxBlocksPerPixel(original));
        } catch (Throwable e) {
            slimefunhelper$warnOnce("override the conflux minimap zoom", e);
            return original;
        }
    }

    /** 读取 conflux 当前档位对应的每像素方块数（仅用于状态日志，失败返回 {@code NaN}）。 */
    @Unique
    private float slimefunhelper$confluxBlocksPerPixel(float[] table) {
        try {
            Field zoom = slimefunhelper$zoomIndexField;
            Object config = slimefunhelper$minimapConfig();
            if (table == null || zoom == null || config == null) {
                return Float.NaN;
            }
            int index = zoom.getInt(config);
            return index >= 0 && index < table.length ? table[index] : Float.NaN;
        } catch (Throwable e) {
            return Float.NaN;
        }
    }
}
