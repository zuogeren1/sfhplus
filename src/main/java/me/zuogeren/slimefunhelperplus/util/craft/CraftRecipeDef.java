package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.Collections;
import java.util.List;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 归一化后的单条合成配方：{@code slotOptions} 与 {@code slotTags} 按行主序排列，
 * {@code fits2x2} 为 {@code true} 时长 4（2×2 槽 1..4），否则长 9（3×3 槽 1..9）；
 * {@code slotTags} 记录槽位对应的原版物品标签（精确单品或空槽为 {@code null}）。
 */
public record CraftRecipeDef(
        ItemStack output,
        String outputCacheKey,
        boolean fits2x2,
        List<List<ItemStack>> slotOptions,
        List<@Nullable TagKey<Item>> slotTags) {

    public CraftRecipeDef(
            ItemStack output,
            String outputCacheKey,
            boolean fits2x2,
            List<List<ItemStack>> slotOptions) {
        this(output, outputCacheKey, fits2x2, slotOptions, emptyTags(slotOptions));
    }

    @Nullable
    public TagKey<Item> slotTag(int index) {
        if (slotTags == null || index < 0 || index >= slotTags.size()) {
            return null;
        }
        return slotTags.get(index);
    }

    private static List<@Nullable TagKey<Item>> emptyTags(@Nullable List<List<ItemStack>> slotOptions) {
        int size = slotOptions == null ? 0 : slotOptions.size();
        return size == 0 ? List.of() : Collections.nCopies(size, null);
    }
}
