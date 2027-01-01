package cn.net.rms.confluxmap.mc.ui;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;

/**
 * conflux-map UI 绘制封装（编译期桩，不参与打包），仅声明覆盖层与菜单渲染使用的最小签名。
 */
public class GuiDraw {
    public GuiDraw() {}

    public PoseStack matrices() {
        return null;
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {}

    public void fillRect(float x1, float y1, float x2, float y2, int color) {}

    public int drawTextWithShadow(Font font, String text, float x, float y, int color) {
        return 0;
    }
}
