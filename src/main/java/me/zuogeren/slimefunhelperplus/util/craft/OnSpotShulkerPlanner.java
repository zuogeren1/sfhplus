package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 基于玩家当前背包散装原料生成「现场合成 1 个空潜影盒」的递归合成步骤（支持原木 → 木板 → 工作台/箱子 → 潜影盒）。
 */
public final class OnSpotShulkerPlanner {
    private OnSpotShulkerPlanner() {}

    /**
     * 按当前背包现有原料构建 1 个空潜影盒的现场合成步骤列表；原料不足时返回 {@code null}。
     */
    @Nullable
    public static List<CraftStep> buildSingleBoxSteps(
            @Nullable Minecraft mc, List<CraftRecipeDef> recipes, boolean needCraftingTable) {
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        ItemStack shell = new ItemStack(Items.SHULKER_SHELL);
        ItemStack chest = new ItemStack(Items.CHEST);
        String boxKey = ItemMatchUtils.toCacheKey(box);
        List<ItemStack> emptyOpt = List.of();
        List<ItemStack> shellOpt = List.of(shell);
        List<ItemStack> chestOpt = List.of(chest);
        List<List<ItemStack>> boxSlots = List.of(
                emptyOpt, shellOpt, emptyOpt, emptyOpt, chestOpt, emptyOpt, emptyOpt, shellOpt, emptyOpt);
        List<ItemStack> boxPattern = List.of(
                ItemStack.EMPTY,
                shell,
                ItemStack.EMPTY,
                ItemStack.EMPTY,
                chest,
                ItemStack.EMPTY,
                ItemStack.EMPTY,
                shell,
                ItemStack.EMPTY);
        CraftRecipeDef boxDef = new CraftRecipeDef(box, boxKey, false, boxSlots);
        CraftStep boxStep = new CraftStep(boxDef, boxPattern, 1, 1);

        if (mc == null || mc.player == null) {
            return List.of(boxStep);
        }

        boolean needChest = ShulkerBoxUtils.countChests(mc) < 1;
        int totalPlanksNeeded = (needChest ? 8 : 0) + (needCraftingTable ? 4 : 0);
        if (totalPlanksNeeded == 0) {
            return List.of(boxStep);
        }

        List<CraftStep> steps = new ArrayList<>();
        // 统计背包内现有各种木板数量（支持混合木板或先由原木合成木板）
        Map<String, ItemStack> plankSamples = new LinkedHashMap<>();
        Map<String, Integer> plankCounts = new LinkedHashMap<>();
        int existingPlanks = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(ItemTags.PLANKS) && ItemMatchUtils.getSlimefunId(s) == null) {
                String k = ItemMatchUtils.toCacheKey(s);
                plankSamples.putIfAbsent(k, s.copyWithCount(1));
                plankCounts.merge(k, s.getCount(), Integer::sum);
                existingPlanks += s.getCount();
            }
        }

        if (existingPlanks < totalPlanksNeeded) {
            int deficitPlanks = totalPlanksNeeded - existingPlanks;
            Map<String, ItemStack> logSamples = new LinkedHashMap<>();
            Map<String, Integer> logCounts = new LinkedHashMap<>();
            for (int i = 0; i < 36; i++) {
                ItemStack s = mc.player.getInventory().getItem(i);
                if (!s.isEmpty() && s.is(ItemTags.LOGS) && ItemMatchUtils.getSlimefunId(s) == null) {
                    String k = ItemMatchUtils.toCacheKey(s);
                    logSamples.putIfAbsent(k, s.copyWithCount(1));
                    logCounts.merge(k, s.getCount(), Integer::sum);
                }
            }
            for (Map.Entry<String, Integer> logEntry : logCounts.entrySet()) {
                if (deficitPlanks <= 0) {
                    break;
                }
                String logKey = logEntry.getKey();
                ItemStack logSample = logSamples.get(logKey);
                int availLogs = logEntry.getValue();
                CraftRecipeDef logToPlanks = findLogToPlanksRecipe(recipes, logSample, logKey);
                if (logToPlanks == null) {
                    continue;
                }
                int outPer = Math.max(1, logToPlanks.output().getCount());
                int crafts = Math.min(availLogs, (deficitPlanks + outPer - 1) / outPer);
                if (crafts <= 0) {
                    continue;
                }
                List<ItemStack> logPattern = List.of(logSample, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
                steps.add(new CraftStep(logToPlanks, logPattern, crafts, crafts * outPer));
                ItemStack plankOut = logToPlanks.output().copyWithCount(1);
                String pk = ItemMatchUtils.toCacheKey(plankOut);
                plankSamples.putIfAbsent(pk, plankOut);
                plankCounts.merge(pk, crafts * outPer, Integer::sum);
                existingPlanks += crafts * outPer;
                deficitPlanks -= crafts * outPer;
            }
        }

        if (existingPlanks < totalPlanksNeeded) {
            return null;
        }

        if (needCraftingTable) {
            List<ItemStack> tablePlanks = allocatePlanksForSlots(plankSamples, plankCounts, 4);
            if (tablePlanks.size() < 4) {
                return null;
            }
            ItemStack table = new ItemStack(Items.CRAFTING_TABLE);
            String tableKey = ItemMatchUtils.toCacheKey(table);
            List<List<ItemStack>> tableSlots = new ArrayList<>(4);
            for (ItemStack p : tablePlanks) {
                tableSlots.add(List.of(p));
            }
            CraftRecipeDef tableDef = new CraftRecipeDef(table, tableKey, true, tableSlots);
            steps.add(new CraftStep(tableDef, tablePlanks, 1, 1));
        }

        if (needChest) {
            List<ItemStack> chestPlanks = allocatePlanksForSlots(plankSamples, plankCounts, 8);
            if (chestPlanks.size() < 8) {
                return null;
            }
            String chestKey = ItemMatchUtils.toCacheKey(chest);
            List<ItemStack> chestPattern = List.of(
                    chestPlanks.get(0),
                    chestPlanks.get(1),
                    chestPlanks.get(2),
                    chestPlanks.get(3),
                    ItemStack.EMPTY,
                    chestPlanks.get(4),
                    chestPlanks.get(5),
                    chestPlanks.get(6),
                    chestPlanks.get(7));
            List<List<ItemStack>> chestSlots = new ArrayList<>(9);
            for (ItemStack p : chestPattern) {
                chestSlots.add(p.isEmpty() ? emptyOpt : List.of(p));
            }
            CraftRecipeDef chestDef = new CraftRecipeDef(chest, chestKey, false, chestSlots);
            steps.add(new CraftStep(chestDef, chestPattern, 1, 1));
        }

        steps.add(boxStep);
        return List.copyOf(steps);
    }

    @Nullable
    private static CraftRecipeDef findLogToPlanksRecipe(
            List<CraftRecipeDef> recipes, ItemStack logSample, String logKey) {
        if (recipes != null) {
            for (CraftRecipeDef def : recipes) {
                if (!def.fits2x2() || !def.output().is(ItemTags.PLANKS)) {
                    continue;
                }
                int nonEmpty = 0;
                boolean matchesLog = false;
                for (int i = 0; i < def.slotOptions().size(); i++) {
                    List<ItemStack> opts = def.slotOptions().get(i);
                    if (opts == null || opts.isEmpty()) {
                        continue;
                    }
                    nonEmpty++;
                    if (ItemMatchUtils.matchesTag(logSample, def.slotTag(i))) {
                        matchesLog = true;
                        continue;
                    }
                    for (ItemStack o : opts) {
                        if (logKey.equals(ItemMatchUtils.toCacheKey(o))) {
                            matchesLog = true;
                            break;
                        }
                    }
                }
                if (nonEmpty == 1 && matchesLog) {
                    return def;
                }
            }
        }
        // JEI/配方书未加载该原木配方时，兜底合成对应原版木板（原木→木板固定为 1 出 4）
        ItemStack fallbackPlank = fallbackPlankForLog(logSample);
        if (fallbackPlank.isEmpty()) {
            return null;
        }
        List<ItemStack> empty = List.of();
        List<List<ItemStack>> slots = List.of(List.of(logSample), empty, empty, empty);
        return new CraftRecipeDef(fallbackPlank, ItemMatchUtils.toCacheKey(fallbackPlank), true, slots);
    }

    private static ItemStack fallbackPlankForLog(ItemStack log) {
        Item item = log.getItem();
        if (item == Items.OAK_LOG || item == Items.OAK_WOOD || item == Items.STRIPPED_OAK_LOG || item == Items.STRIPPED_OAK_WOOD) {
            return new ItemStack(Items.OAK_PLANKS, 4);
        }
        if (item == Items.SPRUCE_LOG || item == Items.SPRUCE_WOOD || item == Items.STRIPPED_SPRUCE_LOG || item == Items.STRIPPED_SPRUCE_WOOD) {
            return new ItemStack(Items.SPRUCE_PLANKS, 4);
        }
        if (item == Items.BIRCH_LOG || item == Items.BIRCH_WOOD || item == Items.STRIPPED_BIRCH_LOG || item == Items.STRIPPED_BIRCH_WOOD) {
            return new ItemStack(Items.BIRCH_PLANKS, 4);
        }
        if (item == Items.JUNGLE_LOG || item == Items.JUNGLE_WOOD || item == Items.STRIPPED_JUNGLE_LOG || item == Items.STRIPPED_JUNGLE_WOOD) {
            return new ItemStack(Items.JUNGLE_PLANKS, 4);
        }
        if (item == Items.ACACIA_LOG || item == Items.ACACIA_WOOD || item == Items.STRIPPED_ACACIA_LOG || item == Items.STRIPPED_ACACIA_WOOD) {
            return new ItemStack(Items.ACACIA_PLANKS, 4);
        }
        if (item == Items.DARK_OAK_LOG || item == Items.DARK_OAK_WOOD || item == Items.STRIPPED_DARK_OAK_LOG || item == Items.STRIPPED_DARK_OAK_WOOD) {
            return new ItemStack(Items.DARK_OAK_PLANKS, 4);
        }
        if (item == Items.MANGROVE_LOG || item == Items.MANGROVE_WOOD || item == Items.STRIPPED_MANGROVE_LOG || item == Items.STRIPPED_MANGROVE_WOOD) {
            return new ItemStack(Items.MANGROVE_PLANKS, 4);
        }
        if (item == Items.CHERRY_LOG || item == Items.CHERRY_WOOD || item == Items.STRIPPED_CHERRY_LOG || item == Items.STRIPPED_CHERRY_WOOD) {
            return new ItemStack(Items.CHERRY_PLANKS, 4);
        }
        if (item == Items.PALE_OAK_LOG || item == Items.PALE_OAK_WOOD || item == Items.STRIPPED_PALE_OAK_LOG || item == Items.STRIPPED_PALE_OAK_WOOD) {
            return new ItemStack(Items.PALE_OAK_PLANKS, 4);
        }
        if (item == Items.CRIMSON_STEM || item == Items.CRIMSON_HYPHAE || item == Items.STRIPPED_CRIMSON_STEM || item == Items.STRIPPED_CRIMSON_HYPHAE) {
            return new ItemStack(Items.CRIMSON_PLANKS, 4);
        }
        if (item == Items.WARPED_STEM || item == Items.WARPED_HYPHAE || item == Items.STRIPPED_WARPED_STEM || item == Items.STRIPPED_WARPED_HYPHAE) {
            return new ItemStack(Items.WARPED_PLANKS, 4);
        }
        return ItemStack.EMPTY;
    }

    private static List<ItemStack> allocatePlanksForSlots(
            Map<String, ItemStack> plankSamples, Map<String, Integer> plankCounts, int slotsNeeded) {
        List<ItemStack> out = new ArrayList<>(slotsNeeded);
        for (Map.Entry<String, Integer> e : plankCounts.entrySet()) {
            int avail = e.getValue();
            if (avail <= 0) {
                continue;
            }
            ItemStack sample = plankSamples.get(e.getKey());
            int take = Math.min(avail, slotsNeeded - out.size());
            for (int i = 0; i < take; i++) {
                out.add(sample);
            }
            e.setValue(avail - take);
            if (out.size() >= slotsNeeded) {
                break;
            }
        }
        return out;
    }
}
