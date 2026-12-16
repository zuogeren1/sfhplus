package me.zuogeren.slimefunhelperplus.mixin;

import me.zuogeren.slimefunhelperplus.util.RestockCameraLock;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 远程取物期间覆盖 {@link Camera#alignWithEntity(float)} 算出的相机坐标，使画面停留在原位不动。
 * 注入点位于 {@code setPosition(DDD)V} 之后、第三人称拉远逻辑之前，因此第一/第三人称与自由转头均保持正常。
 */
@Mixin(Camera.class)
public abstract class CameraLockMixin {
    @Shadow
    private Entity entity;

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Inject(
            method = "alignWithEntity(F)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Camera;setPosition(DDD)V",
                    shift = At.Shift.AFTER))
    private void slimefunhelperplus$lockCameraPosition(float partialTick, CallbackInfo ci) {
        Vec3 locked = RestockCameraLock.getLockedEyePosition(this.entity);
        if (locked != null) {
            this.setPosition(locked.x, locked.y, locked.z);
        }
    }
}
