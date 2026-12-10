package me.zuogeren.slimefunhelperplus.module.quickmenu.mixin;

import java.util.ArrayList;
import java.util.List;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuIntegration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.inorganic.quickmenu.data.ActionButtonData;
import xyz.inorganic.quickmenu.data.ActionButtonDataJSON;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;

/**
 * 反序列化 {@code quickmenu_data.json}（及导入数据）时识别 {@code ["sfhplus", "<screenId>"]} 动作。
 */
@Pseudo
@Mixin(value = ActionButtonDataJSON.class, remap = false)
public abstract class QuickMenuActionJsonMixin {
    @Shadow
    private List<List<String>> actions;

    @Inject(
            method = "toActionButtonData()Lxyz/inorganic/quickmenu/data/ActionButtonData;",
            at = @At("RETURN"))
    private void sfhplus$restoreCustomActions(CallbackInfoReturnable<ActionButtonData> cir) {
        if (this.actions == null || this.actions.isEmpty()) {
            return;
        }
        boolean hasCustom = false;
        for (List<String> row : this.actions) {
            if (row != null && row.size() >= 2 && QuickMenuIntegration.ACTION_TYPE.equals(row.get(0))) {
                hasCustom = true;
                break;
            }
        }
        if (!hasCustom) {
            return;
        }
        ActionButtonData data = cir.getReturnValue();
        if (data == null) {
            return;
        }
        List<ActionData> parsed = data.getActions();
        List<ActionData> rebuilt = new ArrayList<>(this.actions.size());
        int parsedIdx = 0;
        for (List<String> row : this.actions) {
            if (row == null || row.size() < 2) {
                continue;
            }
            String type = row.get(0);
            String value = row.get(1);
            if (QuickMenuIntegration.ACTION_TYPE.equals(type)) {
                rebuilt.add(QuickMenuIntegration.createAction(value));
            } else if ("cmd".equals(type)
                    || "key".equals(type)
                    || "macro".equals(type)
                    || "sleep".equals(type)) {
                if (parsed != null && parsedIdx < parsed.size()) {
                    rebuilt.add(parsed.get(parsedIdx++));
                }
            }
        }
        data.setActions(rebuilt);
    }
}
