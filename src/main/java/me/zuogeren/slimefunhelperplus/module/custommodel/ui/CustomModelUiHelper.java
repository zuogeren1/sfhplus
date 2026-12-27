package me.zuogeren.slimefunhelperplus.module.custommodel.ui;

import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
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

    /** 空槽位底纹：每 6px 画一道浅横线。 */
    static void hatch(VDrawContext ctx, int x, int y, int w, int h, int color) {
        for (int row = y + 3; row < y + h; row += 6) {
            EfCanvas.fill(ctx, x, row, w, 1, color);
        }
    }

    /** 预览舞台的对角取景框角标。 */
    static void cornerMark(VDrawContext ctx, int x, int y, int size, int color, boolean topLeft) {
        if (topLeft) {
            EfCanvas.fill(ctx, x, y, size, 1, color);
            EfCanvas.fill(ctx, x, y, 1, size, color);
        } else {
            EfCanvas.fill(ctx, x, y + size - 1, size, 1, color);
            EfCanvas.fill(ctx, x + size - 1, y, 1, size, color);
        }
    }
}
