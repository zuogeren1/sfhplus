package me.zuogeren.slimefunhelperplus.mixin;

import me.zuogeren.slimefunhelperplus.util.hud.HudGraphicsAccess;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** 暴露 {@link GuiGraphicsExtractor} 的元素提交与裁剪区查询，供独立 2D HUD 矢量绘制工具使用。 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiGraphicsExtractorHudMixin implements HudGraphicsAccess {
    @Shadow
    @Final
    private GuiRenderState guiRenderState;

    @Shadow
    private ActiveTextCollector.Parameters createDefaultTextParameters(float opacity) {
        throw new AssertionError();
    }

    @Override
    public void sfhplus$submitGuiElement(GuiElementRenderState state) {
        this.guiRenderState.addGuiElement(state);
    }

    @Override
    @Nullable
    public ScreenRectangle sfhplus$peekScissor() {
        return this.createDefaultTextParameters(1.0F).scissor();
    }
}
