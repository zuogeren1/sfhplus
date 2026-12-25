package me.zuogeren.slimefunhelperplus.util;

import java.util.Objects;
import java.util.regex.Pattern;
import me.matl114.utils.ItemStackUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 通用物品标识与匹配工具：忽略展示型 Lore，优先按粘液科技 ID、自定义名称与原版注册表 ID 生成稳定键与比对物品。
 */
public final class ItemMatchUtils {
    private static final Pattern COLOR_CODE = Pattern.compile("§.");

    private ItemMatchUtils() {}

    public static String getItemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    @Nullable
    public static String getSlimefunId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        String sfId = ItemStackUtils.getSfId(stack);
        return sfId == null || sfId.isEmpty() ? null : sfId;
    }

    @Nullable
    public static String getCustomNamePlain(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Component custom = stack.get(DataComponents.CUSTOM_NAME);
        if (custom == null) {
            return null;
        }
        return stripColor(custom.getString()).trim();
    }

    public static String displayLabel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "<empty>";
        }
        String sfId = getSlimefunId(stack);
        String name = stripColor(stack.getHoverName().getString()).trim();
        if (sfId != null) {
            return name + " [" + sfId + "]";
        }
        return name.isEmpty() ? getItemId(stack) : name;
    }

    /** 构建用于规则配置与缓存索引的唯一键（粘液物品用 {@code sf:<ID>}，自定义名用 {@code name:<名>}，其余用原版 ID）。 */
    public static String toRuleKey(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        String sfId = getSlimefunId(stack);
        if (sfId != null) {
            return "sf:" + sfId;
        }
        String customName = getCustomNamePlain(stack);
        if (customName != null && !customName.isEmpty()) {
            return "name:" + customName;
        }
        return getItemId(stack);
    }

    public static String toCacheKey(ItemStack stack) {
        String ruleKey = toRuleKey(stack);
        if (!ruleKey.isEmpty()) {
            return ruleKey;
        }
        return getItemId(stack);
    }

    /** 忽略附加 Lore，判断两堆物品是否可视为同一种材料或商品。 */
    public static boolean sameItem(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return false;
        }
        if (!a.is(b.getItem())) {
            return false;
        }
        String sfA = getSlimefunId(a);
        String sfB = getSlimefunId(b);
        if (sfA != null || sfB != null) {
            return Objects.equals(sfA, sfB);
        }
        String customA = getCustomNamePlain(a);
        String customB = getCustomNamePlain(b);
        if (customA != null || customB != null) {
            return Objects.equals(customA, customB);
        }
        return true;
    }

    public static String stripColor(String input) {
        return input == null ? "" : COLOR_CODE.matcher(input).replaceAll("");
    }
}
