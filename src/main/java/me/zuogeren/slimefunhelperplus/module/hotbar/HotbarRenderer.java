package me.zuogeren.slimefunhelperplus.module.hotbar;

import java.util.List;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.GuiPipeline;
//#elseif MC >= 260300
//$$ import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//$$ import net.minecraft.client.renderer.RenderPipelines;
//#else
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
//#endif
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 扩展快捷栏渲染器：复刻原版贴图拼接与物品槽位绘制（兼容材质包）。
 *
 * <p>同时负责计算纵向堆叠时上方原版 HUD（血条、饥饿条、经验/定位栏、物品名与 ActionBar）
 * 需要整体向上顺移的像素高度。
 */
public final class HotbarRenderer {
    private static final Identifier HOTBAR_SPRITE = Identifier.withDefaultNamespace("hud/hotbar");
    private static final Identifier HOTBAR_SELECTION_SPRITE = Identifier.withDefaultNamespace("hud/hotbar_selection");
    private static final Identifier HOTBAR_OFFHAND_LEFT_SPRITE =
            Identifier.withDefaultNamespace("hud/hotbar_offhand_left");
    private static final Identifier HOTBAR_OFFHAND_RIGHT_SPRITE =
            Identifier.withDefaultNamespace("hud/hotbar_offhand_right");
    private static final Identifier HOTBAR_ATTACK_INDICATOR_BACKGROUND_SPRITE =
            Identifier.withDefaultNamespace("hud/hotbar_attack_indicator_background");
    private static final Identifier HOTBAR_ATTACK_INDICATOR_PROGRESS_SPRITE =
            Identifier.withDefaultNamespace("hud/hotbar_attack_indicator_progress");

    private static final int VANILLA_HOTBAR_WIDTH = 182;
    private static final int HOTBAR_HEIGHT = 22;
    private static final int SLOT_STEP = 20;
    private static final int SLOTS_PER_BAR = 9;
    private static final int CENTER_HUD_HALF_WIDTH = 96;
    //#if MC >= 260400
    //$$ private static final GuiPipeline HOTBAR_PIPELINE = GuiPipeline.TEXTURED;
    //#else
    private static final RenderPipeline HOTBAR_PIPELINE = RenderPipelines.GUI_TEXTURED;
    //#endif

    private HotbarRenderer() {}

    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        HotbarModule module = HotbarModule.INSTANCE;
        if (module == null || !module.isActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.getCameraEntity() instanceof Player player) || mc.gameMode == null) {
            return;
        }

        HotbarController controller = module.controller();
        if (player == mc.player) {
            controller.syncCursorForRender(mc.player);
        }

        List<HotbarRowType> displayed = controller.displayedRows();
        if (displayed.isEmpty()) {
            return;
        }

        LayoutMetrics metrics = computeMetrics(mc, graphics.guiWidth(), graphics.guiHeight(), player, module, displayed);
        ItemStack offhand = player.getOffhandItem();
        HumanoidArm offhandArm = player.getMainArm().getOpposite();

        HotbarRowType selectedRow = controller.effectiveSelectedRow(displayed);
        int selectedCol = controller.selectedColumn();

        graphics.pose().pushMatrix();
        graphics.pose().translate(metrics.anchorX, metrics.anchorY);
        if (metrics.scale != 1.0F) {
            graphics.pose().scale(metrics.scale, metrics.scale);
        }

        try {
            if (metrics.horizontal) {
                renderHorizontal(
                        graphics,
                        mc,
                        deltaTracker,
                        player,
                        controller,
                        displayed,
                        selectedRow,
                        selectedCol,
                        offhand,
                        offhandArm,
                        metrics.barLeft,
                        metrics.barWidth);
            } else {
                renderVertical(
                        graphics,
                        mc,
                        deltaTracker,
                        player,
                        controller,
                        displayed,
                        selectedRow,
                        selectedCol,
                        offhand,
                        offhandArm,
                        metrics.barLeft,
                        metrics.rowStep);
            }
        } finally {
            graphics.pose().popMatrix();
        }
    }

    /** 计算上方原版 HUD（血量/经验/定位/物品名/ActionBar）需要上移的像素数；未启用或无需避让时返回 0。 */
    public static float computeVerticalHudShift(Minecraft mc) {
        HotbarModule module = HotbarModule.INSTANCE;
        if (module == null || !module.isActive()) {
            return 0.0F;
        }
        if (mc.player == null || mc.gameMode == null || mc.player.isSpectator()) {
            return 0.0F;
        }
        if (!(mc.getCameraEntity() instanceof Player player)) {
            return 0.0F;
        }
        List<HotbarRowType> displayed = module.controller().displayedRows();
        if (displayed.isEmpty()) {
            return 0.0F;
        }

        int guiWidth = mc.getWindow().getGuiScaledWidth();
        int guiHeight = mc.getWindow().getGuiScaledHeight();
        LayoutMetrics metrics = computeMetrics(mc, guiWidth, guiHeight, player, module, displayed);

        float centerX = guiWidth / 2.0F;
        float screenLeft = metrics.anchorX + metrics.localLeft * metrics.scale;
        float screenRight = metrics.anchorX + metrics.localRight * metrics.scale;
        if (screenRight <= centerX - CENTER_HUD_HALF_WIDTH || screenLeft >= centerX + CENTER_HUD_HALF_WIDTH) {
            return 0.0F;
        }

        float screenTop = metrics.anchorY + metrics.localTop * metrics.scale;
        float vanillaTop = guiHeight - (float) HOTBAR_HEIGHT;
        return Math.max(0.0F, vanillaTop - screenTop);
    }

    private static void renderVertical(
            GuiGraphicsExtractor graphics,
            Minecraft mc,
            DeltaTracker deltaTracker,
            Player player,
            HotbarController controller,
            List<HotbarRowType> displayed,
            HotbarRowType selectedRow,
            int selectedCol,
            ItemStack offhand,
            HumanoidArm offhandArm,
            int barLeft,
            int rowStep) {
        int bottomBarTop = -HOTBAR_HEIGHT;
        for (int rowIdx = 0; rowIdx < displayed.size(); rowIdx++) {
            int barTop = bottomBarTop - rowIdx * rowStep;
            graphics.blitSprite(
                    HOTBAR_PIPELINE, HOTBAR_SPRITE, barLeft, barTop, VANILLA_HOTBAR_WIDTH, HOTBAR_HEIGHT);
            if (displayed.get(rowIdx) == selectedRow) {
                graphics.blitSprite(
                        HOTBAR_PIPELINE,
                        HOTBAR_SELECTION_SPRITE,
                        barLeft - 1 + selectedCol * SLOT_STEP,
                        barTop - 1,
                        24,
                        23);
            }
        }

        drawOffhandFrameAndAttackIndicator(
                graphics, mc, offhand, offhandArm, barLeft, barLeft + VANILLA_HOTBAR_WIDTH, bottomBarTop);

        Inventory inventory = player.getInventory();
        int seed = 1;
        for (int rowIdx = 0; rowIdx < displayed.size(); rowIdx++) {
            HotbarRowType row = displayed.get(rowIdx);
            int itemY = bottomBarTop - rowIdx * rowStep + 3;
            for (int col = 0; col < SLOTS_PER_BAR; col++) {
                int itemX = barLeft + 3 + col * SLOT_STEP;
                ItemStack stack = controller.resolveVisualItem(inventory, row, col);
                extractSlot(graphics, mc, itemX, itemY, deltaTracker, player, stack, seed++);
            }
        }

        drawOffhandItem(graphics, mc, deltaTracker, player, offhand, offhandArm, barLeft, barLeft + VANILLA_HOTBAR_WIDTH, bottomBarTop, seed);
    }

    private static void renderHorizontal(
            GuiGraphicsExtractor graphics,
            Minecraft mc,
            DeltaTracker deltaTracker,
            Player player,
            HotbarController controller,
            List<HotbarRowType> displayed,
            HotbarRowType selectedRow,
            int selectedCol,
            ItemStack offhand,
            HumanoidArm offhandArm,
            int barLeft,
            int barWidth) {
        int barTop = -HOTBAR_HEIGHT;
        int totalBars = displayed.size();
        int totalSlots = totalBars * SLOTS_PER_BAR;

        if (totalBars == 1) {
            graphics.blitSprite(
                    HOTBAR_PIPELINE, HOTBAR_SPRITE, barLeft, barTop, VANILLA_HOTBAR_WIDTH, HOTBAR_HEIGHT);
        } else {
            // 按原版 182x22 切片无缝拼接成一整条超长快捷栏：左 1px 边框 + N*9 个 20px 格槽 + 右 1px 边框
            graphics.blitSprite(
                    HOTBAR_PIPELINE,
                    HOTBAR_SPRITE,
                    VANILLA_HOTBAR_WIDTH,
                    HOTBAR_HEIGHT,
                    0,
                    0,
                    barLeft,
                    barTop,
                    1,
                    HOTBAR_HEIGHT);
            for (int s = 0; s < totalSlots; s++) {
                int sliceTexX = 1 + (s % SLOTS_PER_BAR) * SLOT_STEP;
                graphics.blitSprite(
                        HOTBAR_PIPELINE,
                        HOTBAR_SPRITE,
                        VANILLA_HOTBAR_WIDTH,
                        HOTBAR_HEIGHT,
                        sliceTexX,
                        0,
                        barLeft + 1 + s * SLOT_STEP,
                        barTop,
                        SLOT_STEP,
                        HOTBAR_HEIGHT);
            }
            graphics.blitSprite(
                    HOTBAR_PIPELINE,
                    HOTBAR_SPRITE,
                    VANILLA_HOTBAR_WIDTH,
                    HOTBAR_HEIGHT,
                    VANILLA_HOTBAR_WIDTH - 1,
                    0,
                    barLeft + barWidth - 1,
                    barTop,
                    1,
                    HOTBAR_HEIGHT);
        }

        int selectedRowIdx = Math.max(0, displayed.indexOf(selectedRow));
        int selectedFlat = selectedRowIdx * SLOTS_PER_BAR + selectedCol;
        graphics.blitSprite(
                HOTBAR_PIPELINE,
                HOTBAR_SELECTION_SPRITE,
                barLeft - 1 + selectedFlat * SLOT_STEP,
                barTop - 1,
                24,
                23);

        int barRight = barLeft + barWidth;
        drawOffhandFrameAndAttackIndicator(graphics, mc, offhand, offhandArm, barLeft, barRight, barTop);

        Inventory inventory = player.getInventory();
        int seed = 1;
        int itemY = barTop + 3;
        for (int rowIdx = 0; rowIdx < totalBars; rowIdx++) {
            HotbarRowType row = displayed.get(rowIdx);
            for (int col = 0; col < SLOTS_PER_BAR; col++) {
                int flat = rowIdx * SLOTS_PER_BAR + col;
                int itemX = barLeft + 3 + flat * SLOT_STEP;
                ItemStack stack = controller.resolveVisualItem(inventory, row, col);
                extractSlot(graphics, mc, itemX, itemY, deltaTracker, player, stack, seed++);
            }
        }

        drawOffhandItem(graphics, mc, deltaTracker, player, offhand, offhandArm, barLeft, barRight, barTop, seed);
    }

    private static void drawOffhandFrameAndAttackIndicator(
            GuiGraphicsExtractor graphics,
            Minecraft mc,
            ItemStack offhand,
            HumanoidArm offhandArm,
            int barLeft,
            int barRight,
            int barTop) {
        if (!offhand.isEmpty()) {
            if (offhandArm == HumanoidArm.LEFT) {
                graphics.blitSprite(HOTBAR_PIPELINE, HOTBAR_OFFHAND_LEFT_SPRITE, barLeft - 29, barTop - 1, 29, 24);
            } else {
                graphics.blitSprite(HOTBAR_PIPELINE, HOTBAR_OFFHAND_RIGHT_SPRITE, barRight, barTop - 1, 29, 24);
            }
        }
        if (mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {
            float attackStrengthScale = mc.player.getAttackStrengthScale(0.0F);
            if (attackStrengthScale < 1.0F) {
                int y = barTop + 2;
                int x = offhandArm == HumanoidArm.RIGHT ? barLeft - 22 : barRight + 6;
                int progress = (int) (attackStrengthScale * 19.0F);
                graphics.blitSprite(
                        HOTBAR_PIPELINE, HOTBAR_ATTACK_INDICATOR_BACKGROUND_SPRITE, x, y, 18, 18);
                graphics.blitSprite(
                        HOTBAR_PIPELINE,
                        HOTBAR_ATTACK_INDICATOR_PROGRESS_SPRITE,
                        18,
                        18,
                        0,
                        18 - progress,
                        x,
                        y + 18 - progress,
                        18,
                        progress);
            }
        }
    }

    private static void drawOffhandItem(
            GuiGraphicsExtractor graphics,
            Minecraft mc,
            DeltaTracker deltaTracker,
            Player player,
            ItemStack offhand,
            HumanoidArm offhandArm,
            int barLeft,
            int barRight,
            int barTop,
            int seed) {
        if (offhand.isEmpty()) {
            return;
        }
        int itemY = barTop + 3;
        int itemX = offhandArm == HumanoidArm.LEFT ? barLeft - 26 : barRight + 10;
        extractSlot(graphics, mc, itemX, itemY, deltaTracker, player, offhand, seed);
    }

    private static void extractSlot(
            GuiGraphicsExtractor graphics,
            Minecraft mc,
            int x,
            int y,
            DeltaTracker deltaTracker,
            Player player,
            ItemStack stack,
            int seed) {
        if (stack.isEmpty()) {
            return;
        }
        float pop = stack.getPopTime() - deltaTracker.getGameTimeDeltaPartialTick(false);
        if (pop > 0.0F) {
            float squeeze = 1.0F + pop / 5.0F;
            graphics.pose().pushMatrix();
            graphics.pose().translate(x + 8.0F, y + 12.0F);
            graphics.pose().scale(1.0F / squeeze, (squeeze + 1.0F) / 2.0F);
            graphics.pose().translate(-(x + 8.0F), -(y + 12.0F));
        }

        graphics.item(player, stack, x, y, seed);
        if (pop > 0.0F) {
            graphics.pose().popMatrix();
        }
        graphics.itemDecorations(mc.font, stack, x, y);
    }

    private static LayoutMetrics computeMetrics(
            Minecraft mc,
            int guiWidth,
            int guiHeight,
            Player player,
            HotbarModule module,
            List<HotbarRowType> displayed) {
        boolean horizontal = module.layoutMode.get() == HotbarLayoutMode.HORIZONTAL;
        int totalBars = displayed.size();
        int barWidth = horizontal ? (1 + totalBars * SLOTS_PER_BAR * SLOT_STEP + 1) : VANILLA_HOTBAR_WIDTH;
        int barLeft = -barWidth / 2;
        int rowStep = HOTBAR_HEIGHT + Math.max(0, module.verticalRowGap.get());

        ItemStack offhand = player.getOffhandItem();
        HumanoidArm offhandArm = player.getMainArm().getOpposite();
        boolean hasOffhand = !offhand.isEmpty();
        boolean hasIndicator = mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR;

        int extraLeft = (hasOffhand && offhandArm == HumanoidArm.LEFT) ? 29 : (hasIndicator && offhandArm == HumanoidArm.RIGHT ? 22 : 0);
        int extraRight = (hasOffhand && offhandArm == HumanoidArm.RIGHT) ? 29 : (hasIndicator && offhandArm == HumanoidArm.LEFT ? 22 : 0);

        float localLeft = barLeft - extraLeft;
        float localRight = barLeft + barWidth + extraRight;
        float localTop = horizontal ? -HOTBAR_HEIGHT : -(HOTBAR_HEIGHT + (totalBars - 1) * rowStep);

        float scale = (float) Math.max(0.25D, module.scaling.get());
        if (horizontal && module.autoFitWidth.get()) {
            float maxHalf = Math.max(-localLeft, localRight);
            float availableHalf = Math.max(80.0F, guiWidth / 2.0F - 4.0F);
            if (maxHalf * scale > availableHalf) {
                scale = Math.max(0.35F, availableHalf / maxHalf);
            }
        }

        float anchorX = guiWidth / 2.0F + module.offsetX.get();
        float anchorY = (float) guiHeight + module.offsetY.get();
        return new LayoutMetrics(horizontal, barWidth, barLeft, rowStep, scale, anchorX, anchorY, localLeft, localRight, localTop);
    }

    private record LayoutMetrics(
            boolean horizontal,
            int barWidth,
            int barLeft,
            int rowStep,
            float scale,
            float anchorX,
            float anchorY,
            float localLeft,
            float localRight,
            float localTop) {}
}
