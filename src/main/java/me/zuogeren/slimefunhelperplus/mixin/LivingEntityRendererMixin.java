package me.zuogeren.slimefunhelperplus.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.zuogeren.slimefunhelperplus.module.friendwine.FriendWine;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 「朋友的酒」实体渲染注入：在 {@code LivingEntityRenderer#submit} HEAD 压栈并施加变形，
 * 于 {@code super.submit(...)} 之前出栈，使变形仅作用于模型与装备图层而不影响名字牌、拴绳等。
 * 两次 {@link FriendWine#shouldApply} 仅读配置与实体类型，保证同次调用内压栈与出栈成对。
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At("HEAD"))
    private void sfhplus$friendWineBegin(
            LivingEntityRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector submitNodeCollector,
            CameraRenderState camera,
            CallbackInfo callbackInfo) {
        FriendWine module = FriendWine.INSTANCE;
        if (module == null || !module.shouldApply(state)) {
            return;
        }
        poseStack.pushPose();
        module.applyTransform(poseStack);
    }

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", shift = At.Shift.BEFORE))
    private void sfhplus$friendWineEnd(
            LivingEntityRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector submitNodeCollector,
            CameraRenderState camera,
            CallbackInfo callbackInfo) {
        FriendWine module = FriendWine.INSTANCE;
        if (module == null || !module.shouldApply(state)) {
            return;
        }
        poseStack.popPose();
    }
}
