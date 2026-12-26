package me.zuogeren.slimefunhelperplus.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import me.matl114.utils.ItemStackUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 通用物品标识与匹配工具：忽略展示型 Lore，优先按粘液科技 ID、自定义名称与原版注册表 ID 生成稳定键与比对物品，
 * 并提供原版物品标签（{@link TagKey}）匹配与展示名称格式化能力。
 */
public final class ItemMatchUtils {
    public static final String TAG_KEY_PREFIX = "tag:";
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

    /** 判断物品是否为普通原版物品（非粘液科技物品且无自定义名称），防止特殊道具误命中原版合成标签。 */
    public static boolean isPlainVanillaItem(@Nullable ItemStack stack) {
        return stack != null
                && !stack.isEmpty()
                && getSlimefunId(stack) == null
                && getCustomNamePlain(stack) == null;
    }

    /** 使用原版标签系统判断物品是否属于 {@code tag}，同时排除粘液科技或自定义命名物品。 */
    public static boolean matchesTag(@Nullable ItemStack stack, @Nullable TagKey<Item> tag) {
        return tag != null && isPlainVanillaItem(stack) && stack.is(tag);
    }

    /** 从当前客户端世界注册表解析原版物品标签包含的全部物品样例。 */
    public static List<ItemStack> resolveTagItems(@Nullable Minecraft mc, @Nullable TagKey<Item> tag) {
        if (tag == null) {
            return List.of();
        }
        Optional<HolderSet.Named<Item>> named = Optional.empty();
        if (mc != null && mc.level != null) {
            named = mc.level.registryAccess().lookup(Registries.ITEM).flatMap(lookup -> lookup.get(tag));
        }
        if (named.isEmpty()) {
            named = BuiltInRegistries.ITEM.get(tag);
        }
        if (named.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        for (Holder<Item> holder : named.get()) {
            ItemStack sample = new ItemStack(holder.value());
            if (!sample.isEmpty()) {
                out.add(sample);
            }
        }
        return out;
    }

    public static String toTagCacheKey(TagKey<Item> tag) {
        return TAG_KEY_PREFIX + tag.location();
    }

    public static boolean isTagCacheKey(@Nullable String cacheKey) {
        return cacheKey != null && cacheKey.startsWith(TAG_KEY_PREFIX);
    }

    /** 将内部缓存键转为面向玩家的 ID 展示（例如 {@code tag:minecraft:planks} → {@code #minecraft:planks}）。 */
    public static String formatCacheKeyForDisplay(@Nullable String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) {
            return "-";
        }
        if (cacheKey.startsWith(TAG_KEY_PREFIX)) {
            return "#" + cacheKey.substring(TAG_KEY_PREFIX.length());
        }
        return cacheKey;
    }

    /** 生成原版合成标签的可读中文名称，优先使用已加载的语言文件翻译，其次按常见原版标签规则生成。 */
    public static String displayTagLabel(
            TagKey<Item> tag, @Nullable ItemStack canonicalSample, int optionCount) {
        Identifier loc = tag.location();
        String langKey = "tag.item." + loc.getNamespace() + "." + loc.getPath().replace('/', '.');
        Language lang = Language.getInstance();
        if (lang != null && lang.has(langKey)) {
            String translated = stripColor(lang.getOrDefault(langKey)).trim();
            if (!translated.isEmpty()) {
                return translated;
            }
        }
        if ("minecraft".equals(loc.getNamespace())) {
            String known = knownVanillaTagLabel(loc.getPath());
            if (known != null) {
                return known;
            }
            if ((loc.getPath().endsWith("_logs") || loc.getPath().endsWith("_stems"))
                    && canonicalSample != null
                    && !canonicalSample.isEmpty()) {
                return displayLabel(canonicalSample) + "类";
            }
        }
        if (canonicalSample != null && !canonicalSample.isEmpty()) {
            if (optionCount > 1) {
                return displayLabel(canonicalSample) + "等(" + optionCount + "种)";
            }
            return displayLabel(canonicalSample);
        }
        return "#" + loc.getPath();
    }

    @Nullable
    private static String knownVanillaTagLabel(String path) {
        return switch (path) {
            case "planks", "wooden_tool_materials" -> "任意木板";
            case "logs", "logs_that_burn" -> "任意原木";
            case "wooden_slabs" -> "任意木台阶";
            case "wooden_stairs" -> "任意木楼梯";
            case "wooden_fences" -> "任意木栅栏";
            case "fence_gates" -> "任意栅栏门";
            case "wooden_doors" -> "任意木门";
            case "wooden_trapdoors" -> "任意木活板门";
            case "wooden_buttons" -> "任意木按钮";
            case "wooden_pressure_plates" -> "任意木压力板";
            case "stone_crafting_materials", "stone_tool_materials" -> "任意圆石类";
            case "coals" -> "煤炭/木炭";
            case "wool" -> "任意羊毛";
            case "wool_carpets" -> "任意地毯";
            case "sand", "smelts_to_glass" -> "任意沙子";
            case "soul_fire_base_blocks" -> "灵魂沙/灵魂土";
            case "beds" -> "任意床";
            case "candles" -> "任意蜡烛";
            case "banners" -> "任意旗帜";
            case "shulker_boxes" -> "任意潜影盒";
            case "terracotta" -> "任意陶瓦";
            case "dirt" -> "任意泥土";
            case "leaves" -> "任意树叶";
            case "saplings" -> "任意树苗";
            case "flowers", "small_flowers" -> "任意花";
            case "fishes" -> "任意鱼";
            case "bamboo_blocks" -> "竹块";
            case "copper_tool_materials" -> "铜锭";
            case "iron_tool_materials" -> "铁锭";
            case "gold_tool_materials" -> "金锭";
            case "diamond_tool_materials" -> "钻石";
            default -> null;
        };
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
