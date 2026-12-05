package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.hacks.modules.render.INameTag;
import me.matl114.hacks.modules.render.NameList;
import me.zuogeren.slimefunhelperplus.module.locator.LocatorTrackModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 往官方宿主的 {@link NameList} 列表末尾追加 {@link LocatorTrackModule} 计算出的反推坐标行。
 */
@Mixin(value = INameTag.class, remap = false)
public abstract class NameListLocatorMixin {

    @Shadow
    List<INameTag.PlayerNameTagInfo> nameTagInfos;

    @Inject(method = "onUpdate()V", at = @At("TAIL"), require = 0)
    private void sfhplus$appendLocatorRows(CallbackInfo ci) {
        if (!((Object) this instanceof NameList) || nameTagInfos == null) {
            return;
        }
        LocatorTrackModule module = LocatorTrackModule.getInstance();
        if (module != null) {
            module.appendExtraRows((INameTag) (Object) this, nameTagInfos);
        }
    }
}
