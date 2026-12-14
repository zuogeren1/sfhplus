package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.AbstractElement;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicListWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.basic.HeaderListWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.basic.TooltipHandler;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.task.ClickGui;
import me.zuogeren.slimefunhelperplus.favorites.ModuleFavorites;
import me.zuogeren.slimefunhelperplus.favorites.StarIcon;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 为宿主经典 ClickGui 的模块详细配置页标题栏右上角叠加收藏星星按钮。
 *
 * <p>标题栏原本由单个全宽 {@code ExecutableWidget} 构成，此处用同尺寸 {@code SubScreenWidget} 包裹，
 * 标题本体优先级 0、右上角星星按钮优先级 1，既保留完整标题居中与说明提示，又让星星区域优先响应悬停与点击。
 */
@Mixin(ClickGui.class)
public abstract class ClickGuiFavoriteMixin {

    @Inject(
            method =
                    "createModuleSettingsList(Lme/matl114/hacks/api/BaseModule;Lme/matl114/hacks/modules/task/ClickGui$ClickGuiMetaData;Lme/matl114/gui/WidgetUtils$ConfigScreenLayout;ZLme/matl114/gui/interfaces/ElementFactory;)Lme/matl114/gui/basic/DynamicListWidget;",
            at = @At("RETURN"),
            require = 0)
    private void sfhplus$addHeaderFavoriteStar(
            BaseModule baseModule,
            ClickGui.ClickGuiMetaData metaData,
            WidgetUtils.ConfigScreenLayout layout,
            boolean withTitle,
            ElementFactory displayFactory,
            CallbackInfoReturnable<DynamicListWidget> cir) {
        if (!withTitle || baseModule == null || !baseModule.shouldShowInGui()) {
            return;
        }
        DynamicListWidget result = cir.getReturnValue();
        if (!(result instanceof HeaderListWidget headerList)) {
            return;
        }
        DrawableWidget rawHeader = headerList.getHeader();
        if (!(rawHeader instanceof DynamicListWidget header)) {
            return;
        }
        List<DrawableWidget> children = ((DynamicListWidgetAccessor) header).sfhplus$getChildren();
        if (children == null || children.size() != 1) {
            return;
        }
        DrawableWidget titleWidget = children.get(0);
        int width = titleWidget.width();
        int height = titleWidget.height();
        if (width < height || height <= 0) {
            return;
        }

        header.clearChildren();
        SubScreenWidget composite = new SubScreenWidget(0, 0, width, height);
        titleWidget.setPriority(0);
        composite.addDrawableChild(titleWidget);

        int btnSize = height;
        ExecutableWidget starButton = ExecutableWidget.instance(width - btnSize, 0, btnSize, btnSize);
        starButton.setPriority(1);
        starButton.setElementHandler(new AbstractElement()
                        .withInputHandler((element, mouseX, mouseY, button) -> {
                            if (button == 0) {
                                ModuleFavorites.toggle(baseModule);
                                return true;
                            }
                            return false;
                        })
                        .combineRender((element, context, mouseX, mouseY, delta, alpha, shouldHighlight) -> {
                            int ew = element.getTextureWidth();
                            int eh = element.getTextureHeight();
                            if (shouldHighlight) {
                                context.fill(1, 1, ew - 1, eh - 1, 0x38FFFFFF);
                            }
                            boolean starred = ModuleFavorites.isFavorite(baseModule);
                            int iconSize = Math.max(8, eh - 6);
                            int ix = (ew - iconSize) / 2;
                            int iy = (eh - iconSize) / 2;
                            int color = starred
                                    ? (shouldHighlight ? StarIcon.COLOR_STARRED_HOVER : StarIcon.COLOR_STARRED)
                                    : (shouldHighlight ? StarIcon.COLOR_UNSTARRED_HOVER : StarIcon.COLOR_UNSTARRED);
                            StarIcon.draw(context, ix, iy, iconSize, starred, color);
                        })
                        .withTooltips(TooltipHandler.of(() -> List.of(Component.translatable(
                                ModuleFavorites.isFavorite(baseModule)
                                        ? "widget.click-gui.favorite.unstar"
                                        : "widget.click-gui.favorite.star")))));
        composite.addDrawableChild(starButton);
        header.addDrawableChild(composite);
    }
}
