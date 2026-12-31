package me.zuogeren.slimefunhelperplus.module.custommodel.ui;

import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.screens.social.EntityPortraitWidget;
//#else
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
//#endif

/**
 * 自定义模型选择页与动作预览页共用的 3D 玩家模型预览、底层提取器获取与舞台装饰原语。
 */
final class CustomModelUiHelper {
    private CustomModelUiHelper() {}

    /** 用原版实体预览路径画出当前玩家模型（角度正面朝前，由自定义模型 Mixin 接管渲染）。 */
    static void paintPlayerModel(VDrawContext ctx, int x, int y, int w, int h) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        GuiGraphicsExtractor graphics = extractor(ctx);
        if (graphics == null) {
            return;
        }
        int size = Math.max(8, Math.round(h * 0.45F));
        //#if MC >= 260400
        //$$ EntityPortraitWidget.extractEntityInInventoryFollowsMouse(
        //$$         graphics, x, y, x + w, y + h, size, 0.0F, minecraft.player);
        //#else
        int centerX = x + w / 2;
        int centerY = y + h / 2;
        InventoryScreen.extractEntityInInventoryFollowsMouse(
                graphics, x, y, x + w, y + h, size, 0.0F, centerX, centerY, minecraft.player);
        //#endif
    }

    /** 取底层 {@link GuiGraphicsExtractor}：{@link VDrawContext} 未暴露直接获取器，push 后立即 pop 保持栈平衡。 */
    static GuiGraphicsExtractor extractor(VDrawContext ctx) {
        GuiGraphicsExtractor graphics = ctx.pushMatrix();
        ctx.popMatrix();
        return graphics;
    }

    /** 空槽位底纹：合批绘制柔和细横线。 */
    static void hatch(VDrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            for (int row = y + 4; row < y + h - 2; row += 7) {
                hud.fillRect(x + 2.0F, row, Math.max(0.0F, w - 4.0F), 1.0F, color);
            }
        }
    }

    /** 预览舞台的对角取景框角标（合批绘制）。 */
    static void cornerMark(VDrawContext ctx, int x, int y, int size, int color, boolean topLeft) {
        if (size <= 0 || (color >>> 24) == 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (topLeft) {
                hud.fillRect(x, y, size, 1.0F, color);
                hud.fillRect(x, y, 1.0F, size, color);
            } else {
                hud.fillRect(x, y + size - 1.0F, size, 1.0F, color);
                hud.fillRect(x + size - 1.0F, y, 1.0F, size, color);
            }
        }
    }
}
