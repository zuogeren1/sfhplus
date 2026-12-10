package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.utils.ItemStackUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 跨商店展示物品与背包真实物品的匹配工具。
 *
 * <p>服务端商店通常会往展示物品上追加价格、库存等 {@code Lore}，因此对比时忽略 {@code Lore}，
 * 优先按粘液科技 ID 与基础物品类型/自定义名称比对。
 */
public final class ShopItemMatcher {
    private static final Pattern COLOR_CODE = Pattern.compile("§.");

    private ShopItemMatcher() {}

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

    /** 构建用于写入当前服务器自定义出售名单的规则键（粘液物品用 {@code sf:<ID>}，原版用物品 ID）。 */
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

    /** 构建商店缓存使用的唯一物品键，同一种可交易物品共用同一键。 */
    public static String toCacheKey(ItemStack stack) {
        String ruleKey = toRuleKey(stack);
        if (!ruleKey.isEmpty()) {
            return ruleKey;
        }
        return getItemId(stack);
    }

    /** 忽略 DynamicShop 附加 Lore，判断两堆物品是否可视为同一种商品/待售物。 */
    public static boolean sameTradeItem(ItemStack a, ItemStack b) {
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

    /** 判断背包物品是否命中「自定义可出售名单」（支持可视化原版物品集合 + 按服定制规则列表）。 */
    public static boolean matchesSellFilter(
            ItemStack stack,
            EntrySet<Item> guiItemSet,
            List<String> serverRules,
            boolean whitelistMode) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        boolean matched = false;
        String sfId = getSlimefunId(stack);
        // 带有粘液科技 ID 的物品不按普通原版材质盲目命中 EntrySet，避免误卖粘液机器/材料
        if (sfId == null && guiItemSet != null && guiItemSet.test(stack.getItem())) {
            matched = true;
        }
        if (!matched && serverRules != null && !serverRules.isEmpty()) {
            String itemId = getItemId(stack).toLowerCase(Locale.ROOT);
            String plainHover = stripColor(stack.getHoverName().getString()).trim().toLowerCase(Locale.ROOT);
            String customName = getCustomNamePlain(stack);
            String customLower = customName == null ? "" : customName.toLowerCase(Locale.ROOT);
            for (String rawRule : serverRules) {
                if (rawRule == null) {
                    continue;
                }
                String rule = rawRule.trim();
                if (rule.isEmpty()) {
                    continue;
                }
                if (rule.regionMatches(true, 0, "sf:", 0, 3)) {
                    if (sfId != null && sfId.equalsIgnoreCase(rule.substring(3).trim())) {
                        matched = true;
                        break;
                    }
                } else if (rule.regionMatches(true, 0, "name:", 0, 5)) {
                    String expected = rule.substring(5).trim().toLowerCase(Locale.ROOT);
                    if (!expected.isEmpty() && (expected.equals(customLower) || expected.equals(plainHover))) {
                        matched = true;
                        break;
                    }
                } else {
                    String normalized = rule.toLowerCase(Locale.ROOT);
                    if (!normalized.contains(":")) {
                        normalized = "minecraft:" + normalized;
                    }
                    if (sfId == null && itemId.equals(normalized)) {
                        matched = true;
                        break;
                    }
                    if (sfId != null && sfId.equalsIgnoreCase(rule)) {
                        matched = true;
                        break;
                    }
                }
            }
        }
        return whitelistMode == matched;
    }

    public static String stripColor(String input) {
        return input == null ? "" : COLOR_CODE.matcher(input).replaceAll("");
    }
}
