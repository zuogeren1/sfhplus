package me.zuogeren.slimefunhelperplus.util.hud;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.jetbrains.annotations.Nullable;

/**
 * 位于业务包内的 {@code GuiGraphicsExtractor} 扩展访问接口，由 {@code GuiGraphicsExtractorHudMixin} 实现，
 * 使独立 HUD 矢量绘制库可直接提交自定义 {@link GuiElementRenderState} 并遵循当前裁剪栈。
 */
public interface HudGraphicsAccess {
    void sfhplus$submitGuiElement(GuiElementRenderState state);

    @Nullable
    ScreenRectangle sfhplus$peekScissor();
}
