package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopScreenKind;
import me.zuogeren.slimefunhelperplus.util.ContainerTaskCoordinator;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 商店窗口抓包诊断、追踪日志、原版容器标题识别以及主动扫描/查价时的缓存写入。
 */
public final class ShopDiagnostics {
    private static final Set<String> VANILLA_CONTAINER_TRANSLATION_KEYS = Set.of(
            "container.chest",
            "container.chestDouble",
            "container.enderchest",
            "container.barrel",
            "container.shulkerBox",
            "container.hopper",
            "container.dispenser",
            "container.dropper",
            "container.furnace",
            "container.blast_furnace",
            "container.smoker",
            "container.brewing",
            "container.crafting",
            "container.repair",
            "container.crafter",
            "container.enchant",
            "container.grindstone_title",
            "container.cartography_table",
            "container.loom",
            "container.stonecutter",
            "container.upgrade",
            "container.beacon",
            "container.lectern");

    private static final Set<String> VANILLA_CONTAINER_LITERAL_NAMES = Set.of(
            "箱子",
            "大型箱子",
            "大箱子",
            "陷阱箱",
            "末影箱",
            "木桶",
            "潜影盒",
            "漏斗",
            "投掷器",
            "发射器",
            "熔炉",
            "高炉",
            "烟熏炉",
            "酿造台",
            "工作台",
            "合成",
            "铁砧",
            "附魔台",
            "砂轮",
            "制图台",
            "织布机",
            "切石机",
            "锻造台",
            "信标",
            "合成器",
            "chest",
            "large chest",
            "double chest",
            "trapped chest",
            "ender chest",
            "barrel",
            "shulker box",
            "hopper",
            "dropper",
            "dispenser",
            "furnace",
            "blast furnace",
            "smoker",
            "brewing stand",
            "crafting",
            "anvil",
            "enchant",
            "grindstone",
            "cartography table",
            "loom",
            "stonecutter",
            "smithing table",
            "beacon",
            "crafter");

    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    private boolean debugTrace = false;
    private int inspectUntilTick = -1;
    private boolean pendingSlotSettleCapture = false;
    private int lastManualSlotPacketTick = -100;
    private String lastCapturedFingerprint = "";
    private boolean activeScreenIsVanillaContainer = false;

    public ShopDiagnostics(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public boolean isDebugTrace() {
        return debugTrace;
    }

    public boolean setOrToggleDebugTrace(@Nullable Boolean target) {
        debugTrace = target != null ? target : !debugTrace;
        return debugTrace;
    }

    public void armInspectWindow() {
        inspectUntilTick = Tasks.getTick() + 400;
        Debug.chat("§b[ShopHelper] 已开启 20 秒容器结构抓包：请立即执行 /shop、翻一页并点击任意商品，结果将输出到聊天栏与 latest.log。");
    }

    public boolean isInspectActive() {
        return inspectUntilTick >= 0 && Tasks.getTick() <= inspectUntilTick;
    }

    public boolean isActiveScreenVanillaContainer() {
        return activeScreenIsVanillaContainer;
    }

    public void setActiveScreenVanillaContainer(boolean value) {
        this.activeScreenIsVanillaContainer = value;
    }

    public void resetLastCapturedFingerprint() {
        this.lastCapturedFingerprint = "";
    }

    public void setPendingSlotSettleCapture(boolean value) {
        this.pendingSlotSettleCapture = value;
    }

    public void clearPendingSlotSettle() {
        this.pendingSlotSettleCapture = false;
        this.lastManualSlotPacketTick = -100;
    }

    public void trace(String message) {
        if (debugTrace) {
            Debug.info("[ShopHelper][Trace] " + message);
            Debug.chat("§8[SH] §7" + message);
        }
    }

    public void onPreClickSlot(AbstractContainerMenu menu, SlotClickAction action, int topSize) {
        if (!isInspectActive() || action.slotId() < 0 || action.slotId() >= menu.slots.size()) {
            return;
        }
        ItemStack clicked = menu.getSlot(action.slotId()).getItem();
        String msg = "[Inspect] Click slot="
                + action.slotId()
                + " btn="
                + action.button()
                + " topSize="
                + topSize
                + " item="
                + BuiltInRegistries.ITEM.getKey(clicked.getItem())
                + " name="
                + ShopItemMatcher.stripColor(clicked.getHoverName().getString()).trim();
        Debug.info("[ShopHelper]" + msg);
        Debug.chat("§d[ShopHelper] " + msg);
    }

    public void onOpenScreen(int containerId, Component title, String rawTitle) {
        activeScreenIsVanillaContainer = isVanillaContainerTitle(title, rawTitle);
        lastCapturedFingerprint = "";
        if (isInspectActive() || debugTrace) {
            String msg = "OpenScreen id=" + containerId + " title=\"" + rawTitle + "\"";
            if (isInspectActive()) {
                Debug.chat("§d[ShopHelper][Inspect] " + msg);
            }
            trace(msg);
        }
    }

    public void onSetSlotPacket(int now) {
        lastManualSlotPacketTick = now;
        pendingSlotSettleCapture = true;
    }

    public void onTickSettle(int now) {
        if (pendingSlotSettleCapture
                && ctx.mc.player != null
                && ctx.mc.player.containerMenu instanceof ChestMenu chestMenu
                && now - lastManualSlotPacketTick >= ShopTaskContext.IN_PLACE_QUIET_TICKS) {
            pendingSlotSettleCapture = false;
            if (isInspectActive()) {
                dumpContainerSnapshot("SetSlotSettle", chestMenu, ctx.activeScreenTitle, true);
            }
        }
    }

    public void onLeaveOrWorldSwitch() {
        activeScreenIsVanillaContainer = false;
    }

    public void dumpContainerSnapshot(String source, AbstractContainerMenu menu, String rawTitle) {
        dumpContainerSnapshot(source, menu, rawTitle, true);
    }

    public void dumpContainerSnapshot(
            String source, AbstractContainerMenu menu, String rawTitle, boolean echoToChat) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        ShopScreenKind kind = host.classifyForNavigation(host.currentAdapter(), rawTitle, menu);
        String header = "[Inspect] "
                + source
                + " id="
                + menu.containerId
                + " topSize="
                + topSize
                + " nonEmpty="
                + ShopTaskContext.countTopNonEmpty(menu)
                + " kind="
                + kind
                + " title=\""
                + rawTitle
                + "\"";
        Debug.info("[ShopHelper]" + header);
        if (echoToChat) {
            Debug.chat("§d[ShopHelper] " + header);
        }
        int startRow = Math.max(0, topSize - 9);
        StringBuilder bar = new StringBuilder();
        for (int i = startRow; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) {
                continue;
            }
            if (!bar.isEmpty()) {
                bar.append(" | ");
            }
            String id = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            String name = ShopItemMatcher.stripColor(st.getHoverName().getString()).trim();
            bar.append(i).append(':').append(id).append('x').append(st.getCount());
            if (!name.isEmpty()) {
                bar.append('(').append(name).append(')');
            }
        }
        String rowText = "[Inspect] bottomSlots["
                + startRow
                + ".."
                + (topSize - 1)
                + "]: "
                + (bar.isEmpty() ? "<empty>" : bar.toString());
        Debug.info("[ShopHelper]" + rowText);
        if (echoToChat) {
            Debug.chat("§7[ShopHelper] " + rowText);
        }
    }

    /** 仅在模块主动查价或静默交易窗口内，更新已有商店缓存条目的买卖价与说明，绝不新增未知目录项。 */
    public void captureTradeWindowPrice(AbstractContainerMenu menu, String rawTitle) {
        if (!ctx.module.isActive() || !ctx.isTradePriceCaptureState() || !(menu instanceof ChestMenu)) {
            return;
        }
        if (activeScreenIsVanillaContainer
                || isVanillaContainerTitle(null, rawTitle)
                || isOtherModuleContainerBusy()) {
            return;
        }
        ShopAdapter adapter = host.currentAdapter();
        Optional<ShopServerProfile.CachedShopItem> tradeMeta =
                adapter.extractTradeWindowMetadata(rawTitle, menu);
        if (tradeMeta.isEmpty()) {
            return;
        }
        ShopServerProfile.CachedShopItem meta = tradeMeta.get();
        if (meta.cacheKey.isEmpty()) {
            return;
        }
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        ShopServerProfile.CachedShopItem existing = profile.catalog.get(meta.cacheKey);
        if (existing == null) {
            return;
        }
        boolean dirty = false;
        if (meta.buyPrice >= 0.0D && meta.buyPrice != existing.buyPrice) {
            existing.buyPrice = meta.buyPrice;
            dirty = true;
        }
        if (meta.sellPrice >= 0.0D && meta.sellPrice != existing.sellPrice) {
            existing.sellPrice = meta.sellPrice;
            dirty = true;
        }
        if (!meta.loreLines.isEmpty() && !meta.loreLines.equals(existing.loreLines)) {
            existing.loreLines = new ArrayList<>(meta.loreLines);
            dirty = true;
        }
        if (dirty) {
            existing.updatedAtEpochMs = meta.updatedAtEpochMs;
            ctx.store.saveProfile(profile);
        }
    }

    /** 仅允许在模块主动全店目录扫描（TaskMode.SCAN_CATALOG）时写入商品目录缓存，彻底避免误录普通容器。 */
    public void captureCatalogDuringScan(AbstractContainerMenu menu, String rawTitle) {
        if (!ctx.module.isActive() || !ctx.isCatalogScanCaptureState() || !(menu instanceof ChestMenu)) {
            return;
        }
        if (activeScreenIsVanillaContainer
                || isVanillaContainerTitle(null, rawTitle)
                || isOtherModuleContainerBusy()) {
            return;
        }
        ShopAdapter adapter = host.currentAdapter();
        String pageKey = rawTitle + "|" + ShopTaskContext.shopPageFingerprint(menu);
        if (pageKey.equals(lastCapturedFingerprint)) {
            return;
        }
        List<ShopServerProfile.CachedShopItem> items = adapter.extractCatalogItems(rawTitle, menu);
        if (items.isEmpty()) {
            return;
        }
        lastCapturedFingerprint = pageKey;
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        boolean changed = false;
        Set<String> seenKeys = new HashSet<>();
        for (ShopServerProfile.CachedShopItem entry : items) {
            if (!entry.cacheKey.isEmpty() && seenKeys.add(entry.cacheKey)) {
                ShopServerProfile.CachedShopItem existing = profile.catalog.get(entry.cacheKey);
                if (existing != null) {
                    if (entry.buyPrice < 0.0D && existing.buyPrice >= 0.0D) {
                        entry.buyPrice = existing.buyPrice;
                    }
                    if (entry.sellPrice < 0.0D && existing.sellPrice >= 0.0D) {
                        entry.sellPrice = existing.sellPrice;
                    }
                    if (entry.loreLines.isEmpty()
                            && existing.loreLines != null
                            && !existing.loreLines.isEmpty()) {
                        entry.loreLines = new ArrayList<>(existing.loreLines);
                    }
                }
                profile.catalog.put(entry.cacheKey, entry);
                changed = true;
            }
        }
        if (changed) {
            ctx.store.saveProfile(profile);
        }
    }

    private static boolean isOtherModuleContainerBusy() {
        return ContainerTaskCoordinator.isAnyOtherModuleBusy("shop_helper");
    }

    public static boolean isVanillaContainerTitle(
            @Nullable Component title, @Nullable String rawTitle) {
        if (title != null && title.getContents() instanceof TranslatableContents tc) {
            String key = tc.getKey();
            if (key != null
                    && (key.startsWith("container.")
                            || VANILLA_CONTAINER_TRANSLATION_KEYS.contains(key))) {
                return true;
            }
        }
        String plain = ShopItemMatcher.stripColor(
                rawTitle != null ? rawTitle : (title != null ? title.getString() : "")).trim();
        if (plain.isEmpty()) {
            return false;
        }
        String lower = plain.toLowerCase(Locale.ROOT);
        if (VANILLA_CONTAINER_LITERAL_NAMES.contains(lower)) {
            return true;
        }
        for (String key : VANILLA_CONTAINER_TRANSLATION_KEYS) {
            String localized = ShopItemMatcher.stripColor(Component.translatable(key).getString())
                    .trim()
                    .toLowerCase(Locale.ROOT);
            if (!localized.isEmpty() && localized.equals(lower)) {
                return true;
            }
        }
        return false;
    }
}
