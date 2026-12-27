package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import java.util.List;
import me.matl114.hacks.utils.ClientUtils;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.MaterialFetchScreen;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 Litematica「材料列表」界面底栏追加「商店补全」按钮，点击打开 ShopHelper 缺料选择购买界面。
 */
@Pseudo
@Mixin(value = GuiMaterialList.class, remap = false)
public abstract class LitematicaMaterialListMixin
        extends GuiListBase<MaterialListEntry, Object, WidgetListBase<MaterialListEntry, Object>> {
    @Shadow
    private MaterialListBase materialList;

    protected LitematicaMaterialListMixin(int listX, int listY) {
        super(listX, listY);
    }

    @Inject(method = "createButtons()V", at = @At("RETURN"))
    private void sfhplus$addShopBuyButton(CallbackInfo ci) {
        if (this.materialList == null) {
            return;
        }
        int btnY = this.getScreenHeight() - 36;
        int rightAnchor = this.getScreenWidth() - 10;
        List<ButtonBase> existing = ((GuiBaseButtonAccessor) (Object) this).sfhplus$getButtons();
        if (existing != null) {
            for (ButtonBase b : existing) {
                if (b != null && Math.abs(b.getY() - btnY) <= 2 && b.getX() >= this.getScreenWidth() / 2) {
                    rightAnchor = Math.min(rightAnchor, b.getX() - 4);
                }
            }
        }
        String label = Component.translatable("sfhplus.litematica.button.shop_buy").getString();
        String hover = Component.translatable("sfhplus.litematica.button.shop_buy.tooltip").getString();
        int btnW = this.getStringWidth(label) + 12;
        int btnX = Math.max(12, rightAnchor - btnW);
        ButtonGeneric button = new ButtonGeneric(btnX, btnY, btnW, 20, label, hover);
        this.addButton(
                button,
                (b, mouseButton) -> ClientUtils.setScreen(
                        Minecraft.getInstance(),
                        new LitematicaMaterialBuyScreen(this, this.materialList)));

        String fetchLabel = Component.translatable("sfhplus.litematica.button.litefetch").getString();
        String fetchHover = Component.translatable("sfhplus.litematica.button.litefetch.tooltip").getString();
        int fetchW = this.getStringWidth(fetchLabel) + 12;
        int fetchX = Math.max(12, btnX - fetchW - 4);
        ButtonGeneric fetchButton = new ButtonGeneric(fetchX, btnY, fetchW, 20, fetchLabel, fetchHover);
        this.addButton(
                fetchButton,
                (b, mouseButton) -> ClientUtils.setScreen(
                        Minecraft.getInstance(),
                        new MaterialFetchScreen(this, this.materialList)));
    }
}
