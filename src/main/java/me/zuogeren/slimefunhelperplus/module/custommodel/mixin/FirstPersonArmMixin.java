package me.zuogeren.slimefunhelperplus.module.custommodel.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelManager;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ModelRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 第一人称空手手臂：模型自带 {@code mainEntity.armModel} 时拦截 {@code AvatarRenderer} 的左右手提交并替换为模型手臂。
 * 手部 pass 仅收集 translucent 批次（{@code entityCutout} 会被静默丢弃），故必须使用 {@code entityTranslucent}；
 * 手持有物品时走物品分支，不经过此处。
 */
@Mixin(value = AvatarRenderer.class, priority = 900)
public abstract class FirstPersonArmMixin {

    @Inject(
            //#if MC >= 260400
            //$$ method = "submitRightHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;Z)V",
            //#else
            method = "renderRightHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;Z)V",
            //#endif
            at = @At("HEAD"),
            cancellable = true)
    private void sfhplus$renderRightHand(PoseStack poseStack, SubmitNodeCollector collector, int light,
            Identifier texture, boolean sleeveVisible, CallbackInfo callbackInfo) {
        if (!isActive()) {
            return;
        }
        renderArm(poseStack, collector, light, -0.25F, true);
        callbackInfo.cancel();
    }

    @Inject(
            //#if MC >= 260400
            //$$ method = "submitLeftHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;Z)V",
            //#else
            method = "renderLeftHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;Z)V",
            //#endif
            at = @At("HEAD"),
            cancellable = true)
    private void sfhplus$renderLeftHand(PoseStack poseStack, SubmitNodeCollector collector, int light,
            Identifier texture, boolean sleeveVisible, CallbackInfo callbackInfo) {
        if (!isActive()) {
            return;
        }
        renderArm(poseStack, collector, light, 0.25F, false);
        callbackInfo.cancel();
    }

    @Unique
    private static void renderArm(PoseStack poseStack, SubmitNodeCollector collector, int light,
            float offsetX, boolean rightArm) {
        ModelRuntime arm = CustomModelManager.armRuntime();
        if (arm == null) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        float ageSeconds = player == null ? 0.0F : player.tickCount / 20.0F;
        poseStack.pushPose();
        // 手臂几何按 YSM 模型空间（Y 向上、脚在原点）烘焙，先平移到肩高再镜像到原版手臂空间
        poseStack.translate(offsetX, 1.8F, 0.0F);
        poseStack.scale(-1.0F, -1.0F, 1.0F);
        collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(arm.texture()),
                (pose, buffer) -> arm.renderFirstPerson(pose, buffer, light, ageSeconds, rightArm));
        poseStack.popPose();
    }

    @Unique
    private static boolean isActive() {
        CustomModelModule module = CustomModelModule.INSTANCE;
        return module != null && module.isActive() && module.hideFirstPersonArm.get();
    }
}
