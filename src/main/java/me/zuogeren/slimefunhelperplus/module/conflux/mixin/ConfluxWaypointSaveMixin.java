package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.core.waypoint.WaypointStore;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.waypoints.SfhWaypointPersistence;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截 {@code WaypointIo#saveChecked} 落盘链路：在临时模式下将 {@code SFH} 组从不可变快照中剔除，
 * 并在过滤后内容指纹未变化时取消冗余整文件重写。
 * 使用 {@code @Pseudo} + {@code require = 0}，目标签名变动时自动退回启动清扫。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(targets = "cn.net.rms.confluxmap.core.waypoint.WaypointIo")
public abstract class ConfluxWaypointSaveMixin {

    /** 实际执行序列化写盘的方法名（{@code saveChecked} 无重载，按方法名匹配即可）。 */
    @Unique
    private static final String slimefunhelper$SAVE = "saveChecked";

    /** 每个路径点文件上一次写盘时的「过滤后指纹」；键是文件绝对路径 */
    @Unique
    private static final Map<String, Long> slimefunhelper$lastSaved = new ConcurrentHashMap<>();

    @Unique
    private static final AtomicBoolean slimefunhelper$probeLogged = new AtomicBoolean();

    @ModifyVariable(method = slimefunhelper$SAVE, at = @At("HEAD"), argsOnly = true, index = 1, require = 0)
    private static WaypointStore.State slimefunhelper$dropSfhGroup(WaypointStore.State state) {
        try {
            if (slimefunhelper$probeLogged.compareAndSet(false, true)) {
                Debug.getLogger().info("[ConfluxMapHelper] waypoint save hook is active");
            }
            return SfhWaypointPersistence.filter(state);
        } catch (Throwable ignored) {
            // 过滤失败就按原样保存：宁可多写一组点，也不能让存档写入失败
            return state;
        }
    }

    @Inject(method = slimefunhelper$SAVE, at = @At("HEAD"), cancellable = true, require = 0)
    private static void slimefunhelper$skipUnchanged(
            Path file, WaypointStore.State state, CallbackInfo ci) {
        try {
            Long previous = slimefunhelper$lastSaved.get(file.toString());
            if (previous != null && previous.longValue() == SfhWaypointPersistence.fingerprint(state)) {
                // 内容与上次真正写下去的完全一致（只可能是 SFH 组在变），这次重写纯属浪费
                ci.cancel();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 仅在 {@code saveChecked} 正常返回后记录指纹，避免写盘抛出 {@code IOException} 时误缓存而跳过后续保存。 */
    @Inject(method = slimefunhelper$SAVE, at = @At("RETURN"), require = 0)
    private static void slimefunhelper$rememberSaved(
            Path file, WaypointStore.State state, CallbackInfo ci) {
        try {
            slimefunhelper$lastSaved.put(file.toString(), SfhWaypointPersistence.fingerprint(state));
        } catch (Throwable ignored) {
        }
    }
}
