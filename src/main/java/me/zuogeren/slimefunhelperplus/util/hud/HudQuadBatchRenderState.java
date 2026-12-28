package me.zuogeren.slimefunhelperplus.util.hud;

//#if MC >= 260400
//$$ import net.minecraft.client.gui.GuiPipeline;
//#elseif MC >= 260300
//$$ import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//$$ import net.minecraft.client.renderer.RenderPipelines;
//#else
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
//#endif
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/**
 * 通用亚像素浮点着色四边形批次：依托原版 {@code GUI} 管线（26.1.2–26.3 为 {@code RenderPipelines.GUI}，
 * 26.4+ 为 {@code GuiPipeline.DEFAULT}）在 OpenGL 与 Vulkan 下原生渲染任意抗锯齿斜线、折线、圆角、圆弧与渐变区域。
 */
final class HudQuadBatchRenderState implements GuiElementRenderState {
    //#if MC >= 260400
    //$$ private static final GuiPipeline PIPELINE = GuiPipeline.DEFAULT;
    //#else
    private static final RenderPipeline PIPELINE = RenderPipelines.GUI;
    //#endif

    private final Matrix3x2fc pose;
    private final float[] coords;
    private final int[] colors;
    private final int quadCount;
    @Nullable
    private final ScreenRectangle scissorArea;
    @Nullable
    private final ScreenRectangle bounds;

    HudQuadBatchRenderState(
            Matrix3x2f pose,
            float[] coords,
            int[] colors,
            int quadCount,
            float minX,
            float minY,
            float maxX,
            float maxY,
            @Nullable ScreenRectangle scissorArea) {
        this.pose = pose;
        this.coords = coords;
        this.colors = colors;
        this.quadCount = quadCount;
        this.scissorArea = scissorArea;
        this.bounds = computeBounds(minX, minY, maxX, maxY, pose, scissorArea);
    }

    @Override
    public void buildVertices(VertexConsumer vc) {
        Matrix3x2fc p = this.pose;
        float[] xy = this.coords;
        int[] col = this.colors;
        for (int i = 0; i < this.quadCount; i++) {
            int o = i << 3;
            int co = i << 2;
            vc.addVertexWith2DPose(p, xy[o], xy[o + 1]).setColor(col[co]);
            vc.addVertexWith2DPose(p, xy[o + 2], xy[o + 3]).setColor(col[co + 1]);
            vc.addVertexWith2DPose(p, xy[o + 4], xy[o + 5]).setColor(col[co + 2]);
            vc.addVertexWith2DPose(p, xy[o + 6], xy[o + 7]).setColor(col[co + 3]);
        }
    }

    @Override
    //#if MC >= 260400
    //$$ public GuiPipeline pipeline() {
    //#else
    public RenderPipeline pipeline() {
    //#endif
        return PIPELINE;
    }

    @Override
    public TextureSetup textureSetup() {
        return TextureSetup.noTexture();
    }

    @Override
    @Nullable
    public ScreenRectangle scissorArea() {
        return this.scissorArea;
    }

    @Override
    @Nullable
    public ScreenRectangle bounds() {
        return this.bounds;
    }

    @Nullable
    private static ScreenRectangle computeBounds(
            float minX,
            float minY,
            float maxX,
            float maxY,
            Matrix3x2fc pose,
            @Nullable ScreenRectangle scissorArea) {
        if (maxX <= minX || maxY <= minY) {
            return null;
        }
        int ix0 = (int) Math.floor(minX);
        int iy0 = (int) Math.floor(minY);
        int ix1 = (int) Math.ceil(maxX);
        int iy1 = (int) Math.ceil(maxY);
        int w = ix1 - ix0;
        int h = iy1 - iy0;
        if (w <= 0 || h <= 0) {
            return null;
        }
        ScreenRectangle rect = new ScreenRectangle(ix0, iy0, w, h).transformMaxBounds(pose);
        return scissorArea != null ? scissorArea.intersection(rect) : rect;
    }
}
