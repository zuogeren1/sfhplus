package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 单个服务器地址对应的 ShopHelper 隔离配置与商店索引缓存。 */
public class ShopServerProfile {
    public String serverKey = "";
    public String entryCommand = "";
    public List<RecordedClickStep> entrySteps = new ArrayList<>();
    public List<String> customSellRules = new ArrayList<>();
    public boolean catalogComplete = false;
    public String catalogEntrySignature = "";
    public Map<String, CachedShopItem> catalog = new LinkedHashMap<>();

    public static class RecordedClickStep {
        public int slotIndex;
        public int button;
        public int expectedTopSize;
        public String itemIdHint = "";
        public String itemNameHint = "";

        public RecordedClickStep() {}

        public RecordedClickStep(
                int slotIndex, int button, int expectedTopSize, String itemIdHint, String itemNameHint) {
            this.slotIndex = slotIndex;
            this.button = button;
            this.expectedTopSize = expectedTopSize;
            this.itemIdHint = itemIdHint == null ? "" : itemIdHint;
            this.itemNameHint = itemNameHint == null ? "" : itemNameHint;
        }
    }

    public static class CachedShopItem {
        public String cacheKey = "";
        public String itemId = "";
        public String slimefunId = "";
        public String displayName = "";
        public String shopTitle = "";
        public int slotIndex = -1;
        public double buyPrice = -1.0D;
        public double sellPrice = -1.0D;
        public List<String> loreLines = new ArrayList<>();
        public long updatedAtEpochMs = 0L;
    }
}
