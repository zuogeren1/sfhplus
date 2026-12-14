package me.zuogeren.slimefunhelperplus.favorites;

import me.matl114.versioned.api.VDrawContext;
import net.minecraft.resources.Identifier;

/**
 * 收藏星星图标绘制工具（同时供宿主经典 ClickGui 标题栏与 NewClickGui 复用）。
 *
 * <p>使用 32×32 超采样抗锯齿白底贴图加着色绘制，避免自定义字体缺少 Unicode 星形字形或基线偏移。
 */
public final class StarIcon {
    public static final int COLOR_STARRED = 0xFFFFD54F;
    public static final int COLOR_STARRED_HOVER = 0xFFFFE57F;
    public static final int COLOR_UNSTARRED = 0xFFD8D8E0;
    public static final int COLOR_UNSTARRED_HOVER = 0xFFFFFFFF;

    private static final Identifier STAR_FILLED =
            Identifier.fromNamespaceAndPath("slimefunhelperplus", "textures/gui/star_filled.png");
    private static final Identifier STAR_OUTLINE =
            Identifier.fromNamespaceAndPath("slimefunhelperplus", "textures/gui/star_outline.png");

    private StarIcon() {}

    public static void draw(VDrawContext ctx, int x, int y, int size, boolean filled, int color) {
        if (ctx == null || size <= 0 || (color >>> 24) == 0) {
            return;
        }
        Identifier tex = filled ? STAR_FILLED : STAR_OUTLINE;
        float a = ((color >>> 24) & 0xFF) / 255.0F;
        float r = ((color >> 16) & 0xFF) / 255.0F;
        float g = ((color >> 8) & 0xFF) / 255.0F;
        float b = (color & 0xFF) / 255.0F;
        ctx.setShaderColor(r, g, b, a);
        try {
            ctx.drawTexturedQuad(tex, x, x + size, y, y + size, 0, 0.0F, 1.0F, 0.0F, 1.0F);
        } finally {
            ctx.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        }
    }
}
