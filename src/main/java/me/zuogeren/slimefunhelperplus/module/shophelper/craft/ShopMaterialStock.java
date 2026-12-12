package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 玩家当前可用于材料复用的余量库存快照。
 *
 * <p>分为两部分：
 * <ul>
 *   <li><b>背包直接余量</b>：玩家背包（0..35）中扣除已被材料列表直接缺口占用后的多余材料；
 *   <li><b>潜影盒存量</b>：玩家背包内非空潜影盒里的物品（投影统计不计入盒内物品，可安全放置取出复用）。
 * </ul>
 */
public final class ShopMaterialStock {
    public record ConsumeResult(int looseTaken, int shulkerTaken) {
        public int total() {
            return looseTaken + shulkerTaken;
        }
    }

    private static final class Bucket {
        final String key;
        final ItemStack sample;
        int count;

        Bucket(String key, ItemStack sample, int count) {
            this.key = key;
            this.sample = sample.copyWithCount(1);
            this.count = count;
        }
    }

    private final Map<String, Bucket> loosePool = new LinkedHashMap<>();
    private final Map<String, Bucket> shulkerPool = new LinkedHashMap<>();

    private ShopMaterialStock() {}

    public static ShopMaterialStock empty() {
        return new ShopMaterialStock();
    }

    public static ShopMaterialStock capture(
            @Nullable Minecraft mc, @Nullable Map<String, Integer> reservedLooseByKey) {
        ShopMaterialStock stock = new ShopMaterialStock();
        if (mc == null || mc.player == null) {
            return stock;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (ShopShulkerPacker.isShulkerBox(stack)) {
                List<ItemStack> insideList = ShopShulkerPacker.readShulkerContents(stack);
                for (ItemStack inside : insideList) {
                    addBucket(stock.shulkerPool, inside, inside.getCount());
                }
            } else {
                addBucket(stock.loosePool, stack, stack.getCount());
            }
        }
        if (reservedLooseByKey != null && !reservedLooseByKey.isEmpty()) {
            for (Map.Entry<String, Integer> e : reservedLooseByKey.entrySet()) {
                int reserved = Math.max(0, e.getValue());
                if (reserved <= 0) {
                    continue;
                }
                Bucket b = stock.loosePool.get(e.getKey());
                if (b != null) {
                    b.count = Math.max(0, b.count - reserved);
                    if (b.count == 0) {
                        stock.loosePool.remove(e.getKey());
                    }
                }
            }
        }
        return stock;
    }

    public ShopMaterialStock copy() {
        ShopMaterialStock cloned = new ShopMaterialStock();
        cloned.copyFrom(this);
        return cloned;
    }

    public void copyFrom(ShopMaterialStock other) {
        this.loosePool.clear();
        this.shulkerPool.clear();
        if (other == null) {
            return;
        }
        for (Map.Entry<String, Bucket> e : other.loosePool.entrySet()) {
            Bucket b = e.getValue();
            if (b.count > 0) {
                this.loosePool.put(e.getKey(), new Bucket(b.key, b.sample, b.count));
            }
        }
        for (Map.Entry<String, Bucket> e : other.shulkerPool.entrySet()) {
            Bucket b = e.getValue();
            if (b.count > 0) {
                this.shulkerPool.put(e.getKey(), new Bucket(b.key, b.sample, b.count));
            }
        }
    }

    public int availableLoose(ItemStack sample) {
        Bucket b = findBucket(loosePool, sample, ShopItemMatcher.toCacheKey(sample));
        return b == null ? 0 : b.count;
    }

    public int availableShulker(ItemStack sample) {
        Bucket b = findBucket(shulkerPool, sample, ShopItemMatcher.toCacheKey(sample));
        return b == null ? 0 : b.count;
    }

    public boolean isEmpty() {
        return loosePool.isEmpty() && shulkerPool.isEmpty();
    }

    public boolean hasAnyCandidate(List<ItemStack> options) {
        if (isEmpty() || options == null || options.isEmpty()) {
            return false;
        }
        for (ItemStack opt : options) {
            if (opt == null || opt.isEmpty()) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(opt);
            if (!loosePool.isEmpty() && findBucket(loosePool, opt, key) != null) {
                return true;
            }
            if (!shulkerPool.isEmpty() && findBucket(shulkerPool, opt, key) != null) {
                return true;
            }
        }
        return false;
    }

    public ConsumeResult consume(
            ItemStack sample,
            String cacheKey,
            int neededCount,
            boolean allowLoose,
            boolean allowShulker) {
        if (neededCount <= 0 || sample == null || sample.isEmpty()) {
            return new ConsumeResult(0, 0);
        }
        int remaining = neededCount;
        int looseTaken = 0;
        if (allowLoose && !loosePool.isEmpty()) {
            Bucket b = findBucket(loosePool, sample, cacheKey);
            if (b != null && b.count > 0) {
                looseTaken = Math.min(remaining, b.count);
                b.count -= looseTaken;
                remaining -= looseTaken;
                if (b.count <= 0) {
                    loosePool.remove(b.key);
                }
            }
        }
        int shulkerTaken = 0;
        if (allowShulker && remaining > 0 && !shulkerPool.isEmpty()) {
            Bucket b = findBucket(shulkerPool, sample, cacheKey);
            if (b != null && b.count > 0) {
                shulkerTaken = Math.min(remaining, b.count);
                b.count -= shulkerTaken;
                remaining -= shulkerTaken;
                if (b.count <= 0) {
                    shulkerPool.remove(b.key);
                }
            }
        }
        return new ConsumeResult(looseTaken, shulkerTaken);
    }

    private static void addBucket(Map<String, Bucket> map, ItemStack stack, int count) {
        if (stack == null || stack.isEmpty() || count <= 0) {
            return;
        }
        String key = ShopItemMatcher.toCacheKey(stack);
        if (key.isEmpty()) {
            return;
        }
        Bucket existing = map.get(key);
        if (existing != null) {
            existing.count += count;
        } else {
            map.put(key, new Bucket(key, stack, count));
        }
    }

    @Nullable
    private static Bucket findBucket(Map<String, Bucket> map, ItemStack sample, String cacheKey) {
        if (map.isEmpty()) {
            return null;
        }
        if (cacheKey != null && !cacheKey.isEmpty()) {
            Bucket direct = map.get(cacheKey);
            if (direct != null && direct.count > 0) {
                return direct;
            }
        }
        if (sample != null && !sample.isEmpty()) {
            for (Bucket candidate : map.values()) {
                if (candidate.count > 0 && ShopItemMatcher.sameTradeItem(candidate.sample, sample)) {
                    return candidate;
                }
            }
        }
        return null;
    }
}
