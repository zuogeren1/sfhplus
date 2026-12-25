package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.utils.ItemStackUtils;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.Nullable;

/**
 * 商店展示物品的价格/Lore 解析、出售过滤与缓存匹配工具；通用物品标识与比对委托给 {@link ItemMatchUtils}。
 */
public final class ShopItemMatcher {
    private static final Pattern PRICE_NUMBER = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)");

    private ShopItemMatcher() {}

    public static String getItemId(ItemStack stack) {
        return ItemMatchUtils.getItemId(stack);
    }

    @Nullable
    public static String getSlimefunId(ItemStack stack) {
        return ItemMatchUtils.getSlimefunId(stack);
    }

    @Nullable
    public static String getCustomNamePlain(ItemStack stack) {
        return ItemMatchUtils.getCustomNamePlain(stack);
    }

    public static String displayLabel(ItemStack stack) {
        return ItemMatchUtils.displayLabel(stack);
    }

    public static String toRuleKey(ItemStack stack) {
        return ItemMatchUtils.toRuleKey(stack);
    }

    public static String toCacheKey(ItemStack stack) {
        return ItemMatchUtils.toCacheKey(stack);
    }

    public static boolean sameTradeItem(ItemStack a, ItemStack b) {
        return ItemMatchUtils.sameItem(a, b);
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
        return ItemMatchUtils.stripColor(input);
    }

    /** 从商店展示物品提取精简 Lore 文本，供缓存搜索面板离线展示价格/说明。 */
    public static List<String> extractLoreLines(ItemStack stack, int maxLines) {
        List<String> lines = new ArrayList<>();
        if (stack == null || stack.isEmpty() || maxLines <= 0) {
            return lines;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return lines;
        }
        for (Component lineComp : lore.lines()) {
            String raw = lineComp.getString();
            if (stripColor(raw).trim().isEmpty()) {
                continue;
            }
            lines.add(raw);
            if (lines.size() >= maxLines) {
                break;
            }
        }
        return lines;
    }

    /** 基于 Lore 做最佳猜测提取买价/卖价（[buyPrice, sellPrice]，未匹配为 -1）。 */
    public static double[] parsePricesFromLore(List<String> loreLines) {
        double buy = -1.0D;
        double sell = -1.0D;
        if (loreLines == null) {
            return new double[] {buy, sell};
        }
        for (String raw : loreLines) {
            String clean = stripColor(raw).trim();
            if (clean.isEmpty()) {
                continue;
            }
            String lower = clean.toLowerCase(Locale.ROOT);
            boolean hasBuy = lower.contains("买") || lower.contains("购") || lower.contains("buy");
            boolean hasSell = lower.contains("卖") || lower.contains("售") || lower.contains("sell");
            if (!hasBuy && !hasSell) {
                continue;
            }
            Matcher m = PRICE_NUMBER.matcher(clean.replace(",", ""));
            if (!m.find()) {
                continue;
            }
            try {
                double val = Double.parseDouble(m.group(1));
                if (hasBuy && !hasSell && buy < 0.0D) {
                    buy = val;
                } else if (hasSell && !hasBuy && sell < 0.0D) {
                    sell = val;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return new double[] {buy, sell};
    }

    /** 按缓存记录构建用于 UI 图标展示与匹配的基础物品栈。 */
    public static ItemStack buildSampleFromCache(ShopServerProfile.CachedShopItem cached) {
        if (cached == null || cached.itemId == null || cached.itemId.isBlank()) {
            return ItemStack.EMPTY;
        }
        Identifier id = Identifier.tryParse(cached.itemId);
        if (id == null) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
        if (item == Items.AIR) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = ItemStackUtils.safeItemStack(item);
        if (cached.cacheKey != null && cached.cacheKey.startsWith("name:") && cached.cacheKey.length() > 5) {
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(cached.cacheKey.substring(5)));
        }
        return stack;
    }

    public static boolean matchesCachedTarget(
            ItemStack shopStack, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        if (cached != null && cached.cacheKey != null && !cached.cacheKey.isEmpty()) {
            if (toCacheKey(shopStack).equals(cached.cacheKey)) {
                return true;
            }
        }
        return sameTradeItem(shopStack, sample);
    }

    /** 从二级交易窗的单格买/卖按钮提取单价（自动按档位数量折算成单价，无法识别返回 -1）。 */
    public static double parseUnitPriceFromTradeButton(ItemStack buttonStack, int tierCount) {
        if (buttonStack == null || buttonStack.isEmpty()) {
            return -1.0D;
        }
        List<String> lines = extractLoreLines(buttonStack, 12);
        double fallback = -1.0D;
        for (String raw : lines) {
            String clean = stripColor(raw).replace(",", "").trim();
            if (clean.isEmpty()) {
                continue;
            }
            String lower = clean.toLowerCase(Locale.ROOT);
            if (lower.startsWith("数量")
                    || lower.startsWith("个数")
                    || lower.startsWith("count")
                    || lower.startsWith("amount")) {
                continue;
            }
            boolean hasPriceHint = lower.contains("$")
                    || lower.contains("￥")
                    || lower.contains("价格")
                    || lower.contains("单价")
                    || lower.contains("金额")
                    || lower.contains("花费")
                    || lower.contains("获得")
                    || lower.contains("价值")
                    || lower.contains("金币")
                    || lower.contains("price")
                    || lower.contains("cost");
            Matcher m = PRICE_NUMBER.matcher(clean);
            double lastVal = -1.0D;
            while (m.find()) {
                try {
                    lastVal = Double.parseDouble(m.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
            if (lastVal >= 0.0D) {
                double unit = lastVal / Math.max(1, tierCount);
                if (hasPriceHint) {
                    return unit;
                }
                if (lastVal > 0.0D && fallback < 0.0D) {
                    fallback = unit;
                }
            }
        }
        if (fallback >= 0.0D) {
            return fallback;
        }
        String nameStripped = stripColor(buttonStack.getHoverName().getString())
                .replace(",", "")
                .replaceFirst("(?i)(?:购买|出售|买|卖|buy|sell)\\s*\\d+\\s*(?:个|x)?", "")
                .trim();
        Matcher nm = PRICE_NUMBER.matcher(nameStripped);
        if (nm.find()) {
            try {
                return Double.parseDouble(nm.group(1)) / Math.max(1, tierCount);
            } catch (NumberFormatException ignored) {
            }
        }
        return -1.0D;
    }

    public static String formatPrice(double price) {
        if (price < 0.0D) {
            return "未知";
        }
        long rounded = Math.round(price * 100.0D);
        if (rounded % 100L == 0L) {
            return Long.toString(rounded / 100L);
        }
        if (rounded % 10L == 0L) {
            return String.format(Locale.ROOT, "%.1f", rounded / 100.0D);
        }
        return String.format(Locale.ROOT, "%.2f", rounded / 100.0D);
    }
}
