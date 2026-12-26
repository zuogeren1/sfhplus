package me.zuogeren.slimefunhelperplus.util.craft;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.matl114.hacks.RecipeTasks;
import me.matl114.hacks.utils.recipes.NetworkRecipe;
import me.matl114.hacks.utils.recipes.RecipeIngredient;
import me.matl114.hacks.utils.recipes.WrapRecipe;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.runtime.IJeiRuntime;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.TagKey;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * 合成配方索引：优先从 JEI 运行时读取完整工作台/背包合成配方，并在未安装 JEI 时回退到宿主配方书缓存。
 */
public final class CraftingRecipeIndex {
    private static WeakReference<Level> cachedLevelRef = new WeakReference<>(null);
    private static Object cachedJeiRuntimeRef = null;
    private static int cachedRecipeTaskSize = -1;
    private static List<CraftRecipeDef> cachedRecipes = List.of();

    private CraftingRecipeIndex() {}

    public static boolean isJeiRuntimeAvailable() {
        if (!FabricLoader.getInstance().isModLoaded("jei")) {
            return false;
        }
        return JeiAccess.hasRuntime();
    }

    public static List<CraftRecipeDef> collectCraftingRecipes(Minecraft mc) {
        if (mc == null || mc.level == null) {
            return List.of();
        }
        boolean jeiLoaded = FabricLoader.getInstance().isModLoaded("jei");
        Object jeiRuntime = jeiLoaded ? JeiAccess.runtimeOrNull() : null;
        int recipeTaskSize = RecipeTasks.getAllRecipe().size();
        if (cachedLevelRef.get() == mc.level
                && cachedJeiRuntimeRef == jeiRuntime
                && cachedRecipeTaskSize == recipeTaskSize
                && !cachedRecipes.isEmpty()) {
            return cachedRecipes;
        }

        List<CraftRecipeDef> result = new ArrayList<>();
        ContextMap context = SlotDisplayContext.fromLevel(mc.level);
        Map<SlotDisplay, List<ItemStack>> displayCache = new IdentityHashMap<>();
        boolean collectedFromJei = jeiLoaded && JeiAccess.collect(context, displayCache, result);
        if (!collectedFromJei) {
            // 未安装 JEI 或 JEI 运行时尚未就绪时，回退至服务端同步到配方书的配方
            for (WrapRecipe wrap : RecipeTasks.getAllRecipe().values()) {
                if (wrap instanceof NetworkRecipe netRecipe) {
                    addFromDisplays(netRecipe.entry().display(), context, displayCache, result);
                } else {
                    addFromWrapRecipe(wrap, result);
                }
            }
        }
        ensureShulkerBoxFallbackRecipe(result);
        cachedLevelRef = new WeakReference<>(mc.level);
        cachedJeiRuntimeRef = jeiRuntime;
        cachedRecipeTaskSize = recipeTaskSize;
        cachedRecipes = List.copyOf(result);
        return cachedRecipes;
    }

    private static void ensureShulkerBoxFallbackRecipe(List<CraftRecipeDef> out) {
        String shulkerKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.SHULKER_BOX));
        for (CraftRecipeDef def : out) {
            if (shulkerKey.equals(def.outputCacheKey())) {
                return;
            }
        }
        List<ItemStack> empty = List.of();
        List<ItemStack> shell = List.of(new ItemStack(Items.SHULKER_SHELL));
        List<ItemStack> chest = List.of(new ItemStack(Items.CHEST));
        List<List<ItemStack>> slots = List.of(empty, shell, empty, empty, chest, empty, empty, shell, empty);
        out.add(new CraftRecipeDef(new ItemStack(Items.SHULKER_BOX), shulkerKey, false, slots));
    }

    @Nullable
    private static TagKey<Item> extractSlotTag(@Nullable SlotDisplay display) {
        if (display == null) {
            return null;
        }
        if (display instanceof SlotDisplay.WithRemainder withRemainder) {
            return extractSlotTag(withRemainder.input());
        }
        if (display instanceof SlotDisplay.Composite composite && composite.contents().size() == 1) {
            return extractSlotTag(composite.contents().getFirst());
        }
        if (display instanceof SlotDisplay.TagSlotDisplay tagDisplay) {
            //#if MC >= 260300
            //$$ return tagDisplay.tag().unwrapKey().orElse(null);
            //#else
            return tagDisplay.tag();
            //#endif
        }
        return null;
    }

    private static List<ItemStack> resolveDisplayCached(
            SlotDisplay display, ContextMap context, Map<SlotDisplay, List<ItemStack>> displayCache) {
        List<ItemStack> cached = displayCache.get(display);
        if (cached != null) {
            return cached;
        }
        List<ItemStack> resolved = normalizeOptions(display.resolveForStacks(context));
        if (resolved.isEmpty()) {
            TagKey<Item> tag = extractSlotTag(display);
            if (tag != null) {
                resolved = normalizeOptions(ItemMatchUtils.resolveTagItems(Minecraft.getInstance(), tag));
            }
        }
        displayCache.put(display, resolved);
        return resolved;
    }

    private static void addFromDisplays(
            RecipeDisplay display,
            ContextMap context,
            Map<SlotDisplay, List<ItemStack>> displayCache,
            List<CraftRecipeDef> out) {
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
            List<@Nullable TagKey<Item>> slotTags = new ArrayList<>(gridSize);
            for (int i = 0; i < gridSize; i++) {
                slots.add(List.of());
                slotTags.add(null);
            }
            boolean hasAny = false;
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    SlotDisplay slotDisplay = raw.get(r * w + c);
                    List<ItemStack> cleaned = resolveDisplayCached(slotDisplay, context, displayCache);
                    if (!cleaned.isEmpty()) {
                        hasAny = true;
                        int idx = r * gridW + c;
                        slots.set(idx, cleaned);
                        slotTags.set(idx, extractSlotTag(slotDisplay));
                    }
                }
            }
            if (!hasAny) {
                return;
            }
            out.add(new CraftRecipeDef(
                    outStack.copy(), ItemMatchUtils.toCacheKey(outStack), fits2x2, slots, slotTags));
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
            List<@Nullable TagKey<Item>> nonEmptyTags = new ArrayList<>();
            for (SlotDisplay slot : raw) {
                List<ItemStack> cleaned = resolveDisplayCached(slot, context, displayCache);
                if (cleaned.isEmpty()) {
                    return;
                }
                nonEmpty.add(cleaned);
                nonEmptyTags.add(extractSlotTag(slot));
            }
            boolean fits2x2 = nonEmpty.size() <= 4;
            int gridSize = fits2x2 ? 4 : 9;
            List<List<ItemStack>> slots = new ArrayList<>(gridSize);
            List<@Nullable TagKey<Item>> slotTags = new ArrayList<>(gridSize);
            for (int i = 0; i < gridSize; i++) {
                slots.add(i < nonEmpty.size() ? nonEmpty.get(i) : List.of());
                slotTags.add(i < nonEmptyTags.size() ? nonEmptyTags.get(i) : null);
            }
            out.add(new CraftRecipeDef(
                    outStack.copy(), ItemMatchUtils.toCacheKey(outStack), fits2x2, slots, slotTags));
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
                    outStack.copy(), ItemMatchUtils.toCacheKey(outStack), fits2x2, slots));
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
            return JeiRuntimeBridge.runtime() != null;
        }

        static Object runtimeOrNull() {
            return JeiRuntimeBridge.runtime();
        }

        static boolean collect(
                ContextMap context,
                Map<SlotDisplay, List<ItemStack>> displayCache,
                List<CraftRecipeDef> out) {
            IJeiRuntime runtime = JeiRuntimeBridge.runtime();
            if (runtime == null) {
                return false;
            }
            Consumer<RecipeHolder<CraftingRecipe>> consumer = holder -> {
                if (holder == null || holder.value() == null) {
                    return;
                }
                for (RecipeDisplay display : holder.value().display()) {
                    addFromDisplays(display, context, displayCache, out);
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
