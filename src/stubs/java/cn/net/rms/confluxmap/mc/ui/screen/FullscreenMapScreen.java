package cn.net.rms.confluxmap.mc.ui.screen;

import cn.net.rms.confluxmap.core.task.SessionGuard;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * conflux-map 全屏地图界面（编译期桩，不参与打包；0.1.16+）。
 * 0.1.16 起位置菜单状态迁入 {@code MapLocationMenuController}，此处仅声明 Mixin 注入与反射所需的最小签名。
 */
public abstract class FullscreenMapScreen extends ConfluxScreen {
    protected FullscreenMapScreen() {
        super(null);
    }

    protected void renderContents(cn.net.rms.confluxmap.mc.ui.GuiDraw draw, int mouseX, int mouseY, float tickDelta) {}

    protected void renderAfterWidgets(
            cn.net.rms.confluxmap.mc.ui.GuiDraw draw, int mouseX, int mouseY, float tickDelta) {}

    /** 当前视口是否为实时会话（反射调用）。 */
    private boolean viewingLiveSession() {
        return false;
    }

    /** 获取当前视口会话（反射调用）。 */
    private SessionGuard.Session viewSession() {
        return null;
    }

    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return false;
    }

    public boolean keyPressed(KeyEvent event) {
        return false;
    }
}
