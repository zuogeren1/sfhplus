package me.zuogeren.slimefunhelperplus.module.custommodel.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.concurrent.atomic.AtomicBoolean;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelManager;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ItemClassifier;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ModelRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.model.animal.parrot.ParrotModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.object.equipment.ElytraModel;
import net.minecraft.client.renderer.entity.ParrotRenderer;
import net.minecraft.client.renderer.entity.state.ParrotRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 {@code LivingEntityRenderer#submit} HEAD 取消原版提交，改由 {@code submitCustomGeometry}
 * 输出本地玩家自定义模型，使宿主抓面（ESP/掩膜）共享同一 collector。
 * 手持物、鞘翅与肩头鹦鹉通过模型定位组重新挂回；priority=900 早于 {@code FriendWine}（1000），
 * 避免取消后漏掉其 {@code popPose}。
 */
@Mixin(value = LivingEntityRenderer.class, priority = 900)
public abstract class PlayerModelSubmitMixin {

    @Shadow
    protected abstract void scale(LivingEntityRenderState state, PoseStack poseStack);

    @Shadow
    protected abstract boolean isShaking(LivingEntityRenderState state);

    @Shadow
    protected abstract float getWhiteOverlayProgress(LivingEntityRenderState state);

    @Shadow
    protected abstract float getFlipDegrees();

    @Unique
    private static final float HALF_WIDTH = 0.3F;
    @Unique
    private static final float HEIGHT = 1.8F;

    /** 隐形到看不见身体时原版给的整体 ARGB（{@code LivingEntityRenderer#submit} 里的 654311423）。 */
    @Unique
    private static final int INVISIBLE_TINT = 654311423;
    /** 不透明：{@code ARGB.multiply} 的乘法单位元，原版 {@code getModelTint} 缺省也是它。 */
    @Unique
    private static final int OPAQUE_TINT = -1;
    /** 轮廓趟用的满亮度（原版 {@code submitModel} 给 outline 的那一档）。 */
    @Unique
    private static final int FULL_BRIGHT = 15728880;

    /** 原版翅膀贴图（{@code WingsLayer} 在皮肤没有自带鞘翅/披风时用它）。 */
    @Unique
    private static final Identifier ELYTRA_TEXTURE = Identifier.withDefaultNamespace("textures/entity/equipment/wings/elytra.png");

    @Unique
    private static final AtomicBoolean LOGGED = new AtomicBoolean();


    @Inject(
            method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void sfhplus$renderCustomModel(
            LivingEntityRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            CameraRenderState camera,
            CallbackInfo callbackInfo) {
        CustomModelModule module = CustomModelModule.INSTANCE;
        if (module == null || !module.isActive()) {
            return;
        }
        if (!(state instanceof AvatarRenderState avatar) || avatar.skin == null) {
            return;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        // 卡片预览：合成实体编号认领自己的 runtime，姿态由卡片自己采样好，这里只出图。
        // 走同一条提交路径是为了复用渲染类型、发光趟与图层逻辑，不必另写一套渲染器。
        ModelRuntime card = CustomModelManager.cardRuntime(avatar.id);
        if (card != null) {
            submitCardModel(card, avatar, poseStack, collector, avatar.lightCoords);
            callbackInfo.cancel();
            return;
        }
        if (localPlayer == null || avatar.id != localPlayer.getId()) {
            return;
        }
        int light = avatar.lightCoords;
        // 原版 submitModel 逐顶点写进去的两个通道：受击红闪走 overlay 坐标，隐形走整体 alpha。
        // 自定义几何由 ModelRuntime 出图、它只认 light，所以在这一层把两个通道补回去。
        // 判据照 LivingEntityRenderer#submit 的字节码：bodyVisible = !isInvisible；
        // translucent = !bodyVisible && !isInvisibleToPlayer（只有这一档才给 654311423 的整体 alpha）。
        boolean bodyVisible = !avatar.isInvisible;
        boolean translucent = !bodyVisible && !avatar.isInvisibleToPlayer;
        boolean glowing = avatar.appearsGlowing();
        int overlay = LivingEntityRenderer.getOverlayCoords(avatar, this.getWhiteOverlayProgress(avatar));
        int tint = translucent ? INVISIBLE_TINT : OPAQUE_TINT;
        // PiP 预览由 GuiEntityRenderer 新建未初始化的 CameraRenderState（initialized == false），
        // 世界渲染为 GameRenderer 填充好的实例（initialized == true）；因 GUI 实体延迟提交，
        // 不能用全局标记，必须按 camera.initialized 区分，避免世界玩家跟着播预览动作。
        boolean previewRender = camera != null && !camera.initialized;
        ModelRuntime runtime = previewRender ? CustomModelManager.runtime() : CustomModelManager.worldRuntime();
        if (runtime != null) {
            poseStack.pushPose();
            applyEntityTransform(avatar, poseStack, runtime);
            float ageSeconds = avatar.ageInTicks / 20.0F;
            RenderType mainType = mainRenderType(runtime, bodyVisible, translucent, glowing);
            if (mainType != null) {
                collector.submitCustomGeometry(poseStack, mainType,
                        (pose, buffer) -> runtime.render(pose, tinted(buffer, tint, overlay), light, avatar,
                                localPlayer, ageSeconds));
            }
            // 发光轮廓是原版 submitModel 的第二趟：outlineColor 非 0 时再交一遍几何，
            // 亮度满档、overlay 不参与、颜色取队伍色。HEAD 取消把这一趟一起砍掉了，这里补回来。
            // 主趟本身就是 outline 类型时（隐形 + 发光）原版只交一趟，不能重复提交。
            if (glowing && mainType != null && !mainType.isOutline()) {
                collector.submitCustomGeometry(poseStack, RenderTypes.outline(runtime.texture()),
                        (pose, buffer) -> runtime.render(
                                pose, tinted(buffer, avatar.outlineColor, OverlayTexture.NO_OVERLAY),
                                FULL_BRIGHT, avatar, localPlayer, ageSeconds));
            }
            // 发光骨第二趟：只出 ysmGlow 骨，emissive 渲染类型 + 满亮度，排在主趟之后
            // （与 SPM 的 IGeoRenderer:48-111 同序）。没有发光骨的模型不提交，省一趟空绘制。
            if (mainType != null && runtime.hasGlowBones()) {
                collector.submitCustomGeometry(poseStack,
                        RenderTypes.entityTranslucentEmissive(runtime.texture()),
                        (pose, buffer) -> runtime.renderGlow(pose, tinted(buffer, tint, overlay), FULL_BRIGHT));
            }
            if (mainType != null) {
                renderHeldItems(runtime, localPlayer, poseStack, collector, light);
                renderLayers(runtime, avatar, localPlayer, poseStack, collector, light);
            }
            poseStack.popPose();
            if (LOGGED.compareAndSet(false, true)) {
                CustomModelModule.logDebug("[SFH+] custom model rendered: " + CustomModelManager.loadedFile()
                        + " texture=" + runtime.texture());
            }
        } else {
            Identifier texture = avatar.skin.body().texturePath();
            if (texture == null) {
                return;
            }
            if (bodyVisible || translucent) {
                collector.submitCustomGeometry(poseStack, RenderTypes.entityCutout(texture),
                        (pose, buffer) -> emitBox(pose, tinted(buffer, tint, overlay), light));
            }
            if (LOGGED.compareAndSet(false, true)) {
                CustomModelModule.logDebug("[SFH+] custom model debug box rendered, texture=" + texture);
            }
        }
        callbackInfo.cancel();
    }

    /**
     * 卡片预览出图：直接渲染卡片已采样的姿态快照，不套用世界玩家的实体姿态（睡觉/游泳/潜行）。
     */
    @Unique
    private void submitCardModel(ModelRuntime runtime, AvatarRenderState avatar, PoseStack poseStack,
            SubmitNodeCollector collector, int light) {
        // 卡片走 EntityRenderDispatcher.submit → 原版 LivingEntityRenderer.submit，那里有
        // scale(-1,-1,1) 把 Y 向下的原版模型翻正；我们的几何在反序列化阶段已经是 Y 向上，
        // 再翻一次就是倒立。这里先翻回来抵消掉。
        poseStack.scale(-1.0F, -1.0F, 1.0F);
        // 仅施加模型自身缩放（YSM 默认 0.7），不乘 AvatarRenderer 的 0.9375，与 YSM 选择界面观感对齐
        poseStack.scale(avatar.scale, avatar.scale, avatar.scale);
        poseStack.scale(runtime.heightScale(), runtime.widthScale(), runtime.heightScale());
        RenderType mainType = runtime.hasTranslucentPixels()
                ? RenderTypes.entityTranslucent(runtime.texture())
                : RenderTypes.entityCutout(runtime.texture());
        collector.submitCustomGeometry(poseStack, mainType,
                (pose, buffer) -> runtime.renderSnapshot(pose, buffer, light));
        if (runtime.hasGlowBones()) {
            collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucentEmissive(runtime.texture()),
                    (pose, buffer) -> runtime.renderGlowSnapshot(pose, buffer, FULL_BRIGHT));
        }
    }

    /**
     * 主趟渲染类型，对齐 {@code LivingEntityRenderer#getRenderType}：
     * 半透明隐形走 {@code entityTranslucent}；可见时按贴图是否含半透明像素选 translucent/cutout；
     * 不可见但发光走 {@code outline}；否则返回 {@code null}。
     */
    @Unique
    private static RenderType mainRenderType(ModelRuntime runtime, boolean bodyVisible, boolean translucent,
            boolean glowing) {
        if (translucent) {
            return RenderTypes.entityTranslucent(runtime.texture());
        }
        if (bodyVisible) {
            return runtime.hasTranslucentPixels()
                    ? RenderTypes.entityTranslucent(runtime.texture())
                    : RenderTypes.entityCutout(runtime.texture());
        }
        return glowing ? RenderTypes.outline(runtime.texture()) : null;
    }

    /** 把颜色与 overlay 两个通道钉成给定值的转发器，见 {@link TintedVertexConsumer}。 */
    @Unique
    private static VertexConsumer tinted(VertexConsumer buffer, int color, int overlay) {
        return new TintedVertexConsumer(buffer, color, overlay);
    }

    /**
     * 复刻 {@code LivingEntityRenderer#submit} 的实体系姿势变换。
     * 不施加原版的 {@code scale(-1,-1,1)} 与 {@code translate(0,-1.501,0)}，因 YSM 几何已烘焙为 Y 向上且脚在原点。
     */
    @Unique
    private void applyEntityTransform(AvatarRenderState state, PoseStack poseStack, ModelRuntime runtime) {
        if (state.hasPose(Pose.SLEEPING)) {
            Direction bedOrientation = state.bedOrientation;
            if (bedOrientation != null) {
                float headOffset = state.eyeHeight - 0.1F;
                poseStack.translate(-bedOrientation.getStepX() * headOffset, 0.0F,
                        -bedOrientation.getStepZ() * headOffset);
            }
        }
        poseStack.scale(state.scale, state.scale, state.scale);
        applyPose(state, poseStack);
        // 玩家尺寸缩放（AvatarRenderer 覆写成 0.9375）：vanilla 在 setupRotations 之后做这一步，
        // 少了模型整体会大 6.25%
        this.scale(state, poseStack);
        // 作者声明的整体缩放（默认 0.7）：X/Z 用 heightScale、Y 用 widthScale（对齐 SPM IGeoRenderer#renderEarly）
        poseStack.scale(runtime.heightScale(), runtime.widthScale(), runtime.heightScale());
    }

    /**
     * 复刻 {@code LivingEntityRenderer#setupRotations}（睡觉、倒立、抖动与身体朝向）。
     * 省略死亡翻滚、激流自旋、平飞俯仰与游泳前倾（均由 YSM 模型动画自身驱动），且不改写共享的 {@code state}。
     */
    @Unique
    private void applyPose(AvatarRenderState state, PoseStack poseStack) {
        float bodyRot = state.bodyRot;
        if (this.isShaking(state)) {
            bodyRot += (float) (Math.cos(Mth.floor(state.ageInTicks) * 3.25F) * Math.PI * 0.4F);
        }
        if (!state.hasPose(Pose.SLEEPING)) {
            rotateDegrees(poseStack, Axis.YP, 180.0F - bodyRot);
        }
        if (state.hasPose(Pose.SLEEPING)) {
            Direction bedOrientation = state.bedOrientation;
            rotateDegrees(poseStack, Axis.YP,
                    bedOrientation != null ? bedDirectionYaw(bedOrientation) : bodyRot);
            rotateDegrees(poseStack, Axis.ZP, this.getFlipDegrees());
            rotateDegrees(poseStack, Axis.YP, 270.0F);
        } else if (state.isUpsideDown) {
            poseStack.translate(0.0F, (state.boundingBoxHeight + 0.1F) / state.scale, 0.0F);
            rotateDegrees(poseStack, Axis.ZP, 180.0F);
        }
        // 平飞俯仰与游泳前倾不叠加：YSM 直接继承 LivingEntityRenderer，二者均由 elytra_fly / swim 动画驱动
    }

    /**
     * 原版 {@code LivingEntityRenderer#sleepDirectionToRotation} 是 private static，shadow 不到；
     * 沿用同名会被 Mixin 判成与目标类的成员重名，所以另起一个名字。
     */
    @Unique
    private static float bedDirectionYaw(Direction direction) {
        return switch (direction) {
            case SOUTH -> 90.0F;
            case WEST -> 0.0F;
            case NORTH -> 270.0F;
            case EAST -> 180.0F;
            default -> 0.0F;
        };
    }

    /**
     * {@code PoseStack} 的旋转入口三个版本各不相同（26.3 没有 {@code mulPose(Quaternionfc)}），
     * 但 {@code Pose#rotate(Quaternionfc)} 三者都有、也正是 {@code mulPose} 的内部实现，
     * 走这一层就不必为版本差异拆 {@code //#if}。
     */
    @Unique
    private static void rotateDegrees(PoseStack poseStack, Axis axis, float degrees) {
        poseStack.last().rotate(axis.rotationDegrees(degrees));
    }


    /**
     * 补齐被 HEAD 取消的附加图层（鞘翅、肩头鹦鹉），优先挂在模型定位组上。
     * 不渲染头顶方块/头颅，避免与自定义模型的发型/帽子穿模。
     */
    @Unique
    private static void renderLayers(ModelRuntime runtime, AvatarRenderState avatar, LocalPlayer player,
            PoseStack poseStack, SubmitNodeCollector collector, int light) {
        EntityModelSet models = Minecraft.getInstance().getEntityModels();
        if (models == null) {
            return;
        }
        renderElytra(runtime, avatar, player, poseStack, collector, light, models);
        renderParrots(runtime, avatar, poseStack, collector, light, models);
    }

    /**
     * 鞘翅图层：挂在 {@code ElytraLocator} 上，无该定位组时不绘制（避免倒挂的原版翅膀穿模）。
     */
    @Unique
    private static void renderElytra(ModelRuntime runtime, AvatarRenderState avatar, LocalPlayer player,
            PoseStack poseStack, SubmitNodeCollector collector, int light, EntityModelSet models) {
        ItemStack chest = avatar.chestEquipment;
        if (chest == null || chest.isEmpty() || !chest.is(Items.ELYTRA)) {
            return;
        }
        ElytraModel model = new ElytraModel(models.bakeLayer(ModelLayers.ELYTRA));
        model.setupAnim(avatar);
        Identifier texture = elytraTexture(avatar);
        int count = runtime.locatorGroupSize("ElytraLocator");
        if (count == 0) {
            return;
        }
        for (int i = 0; i < count; i++) {
            Matrix4f locator = runtime.locatorMatrix("ElytraLocator", i);
            if (locator == null) {
                continue;
            }
            poseStack.pushPose();
            poseStack.mulPose(locator);
            // 紧跟 locator 做 translate(0, 1.5, 0) · rotZ(180°)，不做 widthScale 补偿；缩放固定取 1.0
            poseStack.translate(0.0F, 1.5F, 0.0F);
            rotateDegrees(poseStack, Axis.ZP, 180.0F);
            poseStack.scale(1.0F, 1.0F, 1.0F);
            submitModel(collector, model, avatar, poseStack, texture, light);
            poseStack.popPose();
        }
    }

    /** 鞘翅贴图：皮肤自带优先，其次披风（且披风可见），最后原版翅膀贴图。 */
    @Unique
    private static Identifier elytraTexture(AvatarRenderState avatar) {
        PlayerSkin skin = avatar.skin;
        if (skin != null) {
            if (skin.elytra() != null) {
                return skin.elytra().texturePath();
            }
            if (skin.cape() != null && avatar.showCape) {
                return skin.cape().texturePath();
            }
        }
        return ELYTRA_TEXTURE;
    }

    /** 肩头鹦鹉图层：优先挂在 {@code *ShoulderLocator}，缺省退回原版身体偏移。 */
    @Unique
    private static void renderParrots(ModelRuntime runtime, AvatarRenderState avatar, PoseStack poseStack,
            SubmitNodeCollector collector, int light, EntityModelSet models) {
        if (avatar.parrotOnLeftShoulder == null && avatar.parrotOnRightShoulder == null) {
            return;
        }
        ParrotModel model = new ParrotModel(models.bakeLayer(ModelLayers.PARROT));
        renderParrot(runtime, avatar, poseStack, collector, light, model, avatar.parrotOnLeftShoulder, true);
        renderParrot(runtime, avatar, poseStack, collector, light, model, avatar.parrotOnRightShoulder, false);
    }

    @Unique
    private static void renderParrot(ModelRuntime runtime, AvatarRenderState avatar, PoseStack poseStack,
            SubmitNodeCollector collector, int light, ParrotModel model, Parrot.Variant variant,
            boolean leftShoulder) {
        if (variant == null) {
            return;
        }
        String locator = leftShoulder ? "LeftShoulderLocator" : "RightShoulderLocator";
        int count = runtime.locatorGroupSize(locator);
        ParrotRenderState state = parrotState(avatar, variant);
        if (count == 0) {
            poseStack.pushPose();
            poseStack.translate(leftShoulder ? 0.4F : -0.4F, avatar.isCrouching ? -1.3F : -1.5F, 0.0F);
            model.setupAnim(state);
            submitModel(collector, model, state, poseStack, ParrotRenderer.getVariantTexture(variant), light);
            poseStack.popPose();
            return;
        }
        for (int i = 0; i < count; i++) {
            Matrix4f locatorPose = runtime.locatorMatrix(locator, i);
            if (locatorPose == null) {
                continue;
            }
            poseStack.pushPose();
            poseStack.mulPose(locatorPose);
            poseStack.translate(0.0F, 1.5F, 0.0F);
            rotateDegrees(poseStack, Axis.ZP, 180.0F);
            // 抵消 applyEntityTransform 已施加的模型整体缩放
            poseStack.scale(1.0F / runtime.heightScale(), 1.0F / runtime.widthScale(),
                    1.0F / runtime.heightScale());
            model.setupAnim(state);
            submitModel(collector, model, state, poseStack, ParrotRenderer.getVariantTexture(variant), light);
            poseStack.popPose();
        }
    }

    /** 肩头鹦鹉的渲染状态：原版 {@code ParrotOnShoulderLayer} 只填这几个字段。 */
    @Unique
    private static ParrotRenderState parrotState(AvatarRenderState avatar, Parrot.Variant variant) {
        ParrotRenderState state = new ParrotRenderState();
        state.pose = ParrotModel.Pose.ON_SHOULDER;
        state.variant = variant;
        state.ageInTicks = avatar.ageInTicks;
        state.walkAnimationPos = avatar.walkAnimationPos;
        state.walkAnimationSpeed = avatar.walkAnimationSpeed;
        state.yRot = avatar.yRot;
        state.xRot = avatar.xRot;
        return state;
    }

    /** 提交原版模型；26.2 末尾多 {@code CrumblingOverlay} 参数，26.3+ 移除。 */
    @Unique
    private static <S> void submitModel(SubmitNodeCollector collector, net.minecraft.client.model.Model<? super S> model,
            S state, PoseStack poseStack, Identifier texture, int light) {
//#if MC >= 260300
//$$         collector.submitModel(model, state, poseStack, texture, light, OverlayTexture.NO_OVERLAY, -1);
//#else
        collector.submitModel(model, state, poseStack, texture, light, OverlayTexture.NO_OVERLAY, -1, null);
//#endif
    }

    @Unique
    private static void renderHeldItems(ModelRuntime runtime, LocalPlayer player, PoseStack poseStack,
            SubmitNodeCollector collector, int light) {
        ItemModelResolver resolver = Minecraft.getInstance().getItemModelResolver();
        if (resolver == null) {
            return;
        }
        HumanoidArm mainArm = player.getMainArm();
        HumanoidArm offArm = mainArm == HumanoidArm.LEFT ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
        renderHeldItem(runtime, resolver, player, player.getMainHandItem(), mainArm, poseStack, collector, light);
        renderHeldItem(runtime, resolver, player, player.getOffhandItem(), offArm, poseStack, collector, light);
    }

    @Unique
    private static void renderHeldItem(ModelRuntime runtime, ItemModelResolver resolver, LocalPlayer player,
            ItemStack stack, HumanoidArm arm, PoseStack poseStack, SubmitNodeCollector collector, int light) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        boolean rightHand = arm == HumanoidArm.RIGHT;
        // 模型自己在 *Sword 锚点下画了剑：再叠一把原版剑就是双剑（SPM SwordReplacementHelper:20-30）
        if (stack.is(ItemTags.SWORDS) && runtime.hasSwordGeometry(rightHand)) {
            return;
        }
        Matrix4f hand = runtime.handItemMatrix(rightHand, ItemClassifier.grip(stack));
        if (hand == null) {
            return;
        }
        ItemDisplayContext context = rightHand
                ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        ItemStackRenderState renderState = new ItemStackRenderState();
        resolver.updateForTopItem(renderState, stack, context, player.level(), player,
                player.getId() + context.ordinal());
        poseStack.pushPose();
        poseStack.mulPose(hand);
        renderState.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, 0);
        poseStack.popPose();
    }

    @Unique
    private static void emitBox(PoseStack.Pose pose, VertexConsumer buffer, int light) {
        float x0 = -HALF_WIDTH;
        float x1 = HALF_WIDTH;
        float y0 = 0.0F;
        float y1 = HEIGHT;
        float z0 = -HALF_WIDTH;
        float z1 = HALF_WIDTH;

        // +X
        emitQuad(buffer, pose, light, 1.0F, 0.0F, 0.0F,
                x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1);
        // -X
        emitQuad(buffer, pose, light, -1.0F, 0.0F, 0.0F,
                x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        // +Z
        emitQuad(buffer, pose, light, 0.0F, 0.0F, 1.0F,
                x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
        // -Z
        emitQuad(buffer, pose, light, 0.0F, 0.0F, -1.0F,
                x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0);
        // +Y
        emitQuad(buffer, pose, light, 0.0F, 1.0F, 0.0F,
                x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
        // -Y
        emitQuad(buffer, pose, light, 0.0F, -1.0F, 0.0F,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
    }

    @Unique
    private static void emitQuad(
            VertexConsumer buffer,
            PoseStack.Pose pose,
            int light,
            float nx, float ny, float nz,
            float ax, float ay, float az,
            float bx, float by, float bz,
            float cx, float cy, float cz,
            float dx, float dy, float dz) {
        emitVertex(buffer, pose, light, ax, ay, az, 0.0F, 1.0F, nx, ny, nz);
        emitVertex(buffer, pose, light, bx, by, bz, 1.0F, 1.0F, nx, ny, nz);
        emitVertex(buffer, pose, light, cx, cy, cz, 1.0F, 0.0F, nx, ny, nz);
        emitVertex(buffer, pose, light, dx, dy, dz, 0.0F, 0.0F, nx, ny, nz);
    }

    @Unique
    private static void emitVertex(
            VertexConsumer buffer,
            PoseStack.Pose pose,
            int light,
            float x, float y, float z,
            float u, float v,
            float nx, float ny, float nz) {
        buffer.addVertex(pose, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(pose, nx, ny, nz);
    }

    /**
     * 覆写颜色与 overlay 的顶点转发器，用于把受击红闪、隐形 alpha 与发光轮廓色叠加到
     * {@link ModelRuntime#render} 输出的几何上。
     */
    private static final class TintedVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final int color;
        private final int overlay;

        TintedVertexConsumer(VertexConsumer delegate, int color, int overlay) {
            this.delegate = delegate;
            this.color = color;
            this.overlay = overlay;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            this.delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.delegate.setColor(this.color);
            return this;
        }

        @Override
        public VertexConsumer setColor(int argb) {
            this.delegate.setColor(this.color);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            this.delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            this.delegate.setUv2(u, v);
            return this;
        }

//#if MC >= 260300
//$$         /** 26.3 的第三组 uv 是贴片/闪光用的 decal uv，与颜色/overlay 无关，原样转发。 */
//$$         @Override
//$$         public VertexConsumer setUv3(float u, float v) {
//$$             this.delegate.setUv3(u, v);
//$$             return this;
//$$         }
//#endif

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            this.delegate.setNormal(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            this.delegate.setLineWidth(width);
            return this;
        }

        @Override
        public VertexConsumer setOverlay(int packedOverlay) {
            this.delegate.setOverlay(this.overlay);
            return this;
        }

        @Override
        public VertexConsumer setLight(int packedLight) {
            this.delegate.setLight(packedLight);
            return this;
        }
    }
}