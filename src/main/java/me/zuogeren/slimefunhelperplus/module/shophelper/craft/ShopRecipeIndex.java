package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import me.matl114.hacks.RecipeTasks;
import me.matl114.hacks.utils.recipes.NetworkRecipe;
import me.matl114.hacks.utils.recipes.RecipeIngredient;
import me.matl114.hacks.utils.recipes.WrapRecipe;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.jei.ShopHelperJeiPlugin;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.runtime.IJeiRuntime;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/**
 * 合成配方索引：优先从 JEI 运行时读取完整工作台/背包合成配方，并在未安装 JEI 时回退到宿主配方书缓存。
 */
public final class ShopRecipeIndex {
    private ShopRecipeIndex() {}

    /**
     * 归一化后的单条合成配方：
     * <ul>
     *   <li>{@code fits2x2=true} 时 {@code slotOptions} 长度为 4（按 2x2 行主序对应槽位 1..4）；
     *   <li>{@code fits2x2=false} 时 {@code slotOptions} 长度为 9（按 3x3 行主序对应槽位 1..9）。
     * </ul>
     */
    public record CraftRecipeDef(
            ItemStack output,
            String outputCacheKey,
            boolean fits2x2,
            List<List<ItemStack>> slotOptions) {}

    public static boolean isJeiRuntimeAvailable() {
        if (!FabricLoader.getInstance().isModLoaded("jei")) {
            return false;
        }
        return JeiAccess.hasRuntime();
    }

    public static List<CraftRecipeDef> collectCraftingRecipes(Minecraft mc) {
        List<CraftRecipeDef> result = new ArrayList<>();
        if (mc == null || mc.level == null) {
            return result;
        }
        ContextMap context = SlotDisplayContext.fromLevel(mc.level);
        if (FabricLoader.getInstance().isModLoaded("jei")
                && JeiAccess.collect(context, result)) {
            return result;
        }
        // 未安装 JEI 或 JEI 运行时尚未就绪时，回退至服务端同步到配方书的配方
        for (WrapRecipe wrap : RecipeTasks.getAllRecipe().values()) {
            if (wrap instanceof NetworkRecipe netRecipe) {
                addFromDisplays(netRecipe.entry().display(), context, result);
            } else {
                addFromWrapRecipe(wrap, result);
            }
        }
        return result;
    }

    private static void addFromDisplays(
            RecipeDisplay display, ContextMap context, List<CraftRecipeDef> out) {
        if (display instanceof ShapedCraftingRecipeDisplay shaped) {
            List<ItemStack> outputs = shaped.result().resolveForStacks(context);
            if (outputs.isEmpty()) {
                return;
            }
            ItemStack outStack = outputs.get(0);
            if (outStack.isEmpty()) {
                return;
            }
            int w = shaped.width();
            int h = shaped.height();
            List<SlotDisplay> raw = shaped.ingredients();
            if (w <= 0 || h <= 0 || w > 3 || h > 3 || raw.size() < w * h) {
                return;
            }
            boolean fits2x2 = w <= 2 && h <= 2;
            int gridW = fits2x2 ? 2 : 3;
            int gridSize = gridW * gridW;
            List<List<ItemStack>> slots = new ArrayList<>(gridSize);
            for (int i = 0; i < gridSize; i++) {
                slots.add(List.of());
            }
            boolean hasAny = false;
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    List<ItemStack> resolved = raw.get(r * w + c).resolveForStacks(context);
                    List<ItemStack> cleaned = normalizeOptions(resolved);
                    if (!cleaned.isEmpty()) {
                        hasAny = true;
                        slots.set(r * gridW + c, cleaned);
                    }
                }
            }
            if (!hasAny) {
                return;
            }
            out.add(new CraftRecipeDef(
                    outStack.copy(), ShopItemMatcher.toCacheKey(outStack), fits2x2, slots));
        } else if (display instanceof ShapelessCraftingRecipeDisplay shapeless) {
            List<ItemStack> outputs = shapeless.result().resolveForStacks(context);
            if (outputs.isEmpty()) {
                return;
            }
            ItemStack outStack = outputs.get(0);
            if (outStack.isEmpty()) {
                return;
            }
            List<SlotDisplay> raw = shapeless.ingredients();
            if (raw.isEmpty() || raw.size() > 9) {
                return;
            }
            List<List<ItemStack>> nonEmpty = new ArrayList<>();
            for (SlotDisplay slot : raw) {
                List<ItemStack> cleaned = normalizeOptions(slot.resolveForStacks(context));
                if (cleaned.isEmpty()) {
                    return;
                }
                nonEmpty.add(cleaned);
            }
            boolean fits2x2 = nonEmpty.size() <= 4;
            int gridSize = fits2x2 ? 4 : 9;
            List<List<ItemStack>> slots = new ArrayList<>(gridSize);
            for (int i = 0; i < gridSize; i++) {
                slots.add(i < nonEmpty.size() ? nonEmpty.get(i) : List.of());
            }
            out.add(new CraftRecipeDef(
                    outStack.copy(), ShopItemMatcher.toCacheKey(outStack), fits2x2, slots));
        }
    }

    private static void addFromWrapRecipe(WrapRecipe wrap, List<CraftRecipeDef> out) {
        ItemStack outStack = wrap.getResultItem();
        RecipeIngredient[] ings = wrap.ingredient();
        if (outStack == null || outStack.isEmpty() || ings == null || ings.length != 9) {
            return;
        }
        boolean fits2x2 = isEmptyIng(ings[2])
                && isEmptyIng(ings[5])
                && isEmptyIng(ings[6])
                && isEmptyIng(ings[7])
                && isEmptyIng(ings[8]);
        int gridSize = fits2x2 ? 4 : 9;
        List<List<ItemStack>> slots = new ArrayList<>(gridSize);
        boolean hasAny = false;
        if (fits2x2) {
            int[] map = {0, 1, 3, 4};
            for (int idx : map) {
                List<ItemStack> opts = normalizeArray(ings[idx].matchingStack());
                if (!opts.isEmpty()) {
                    hasAny = true;
                }
                slots.add(opts);
            }
        } else {
            for (int i = 0; i < 9; i++) {
                List<ItemStack> opts = normalizeArray(ings[i].matchingStack());
                if (!opts.isEmpty()) {
                    hasAny = true;
                }
                slots.add(opts);
            }
        }
        if (hasAny) {
            out.add(new CraftRecipeDef(
                    outStack.copy(), ShopItemMatcher.toCacheKey(outStack), fits2x2, slots));
        }
    }

    private static boolean isEmptyIng(RecipeIngredient ing) {
        return ing == null || ing.matchingStack() == null || ing.matchingStack().length == 0;
    }

    private static List<ItemStack> normalizeArray(ItemStack[] arr) {
        if (arr == null || arr.length == 0) {
            return List.of();
        }
        return normalizeOptions(List.of(arr));
    }

    private static List<ItemStack> normalizeOptions(List<ItemStack> resolved) {
        if (resolved == null || resolved.isEmpty()) {
            return List.of();
        }
        List<ItemStack> list = new ArrayList<>(resolved.size());
        for (ItemStack s : resolved) {
            if (s != null && !s.isEmpty()) {
                list.add(s.copyWithCount(1));
            }
        }
        return list;
    }

    /** 隔离 JEI 类引用，确保未安装 JEI 时不会触发类加载异常。 */
    private static final class JeiAccess {
        static boolean hasRuntime() {
            return ShopHelperJeiPlugin.runtime() != null;
        }

        static boolean collect(ContextMap context, List<CraftRecipeDef> out) {
            IJeiRuntime runtime = ShopHelperJeiPlugin.runtime();
            if (runtime == null) {
                return false;
            }
            Consumer<RecipeHolder<CraftingRecipe>> consumer = holder -> {
                if (holder == null || holder.value() == null) {
                    return;
                }
                for (RecipeDisplay display : holder.value().display()) {
                    addFromDisplays(display, context, out);
                }
            };
            runtime.getRecipeManager()
                    .createRecipeLookup(RecipeTypes.CRAFTING)
                    .includeHidden()
                    .get()
                    .forEach(consumer);
            return !out.isEmpty();
        }
    }
}
