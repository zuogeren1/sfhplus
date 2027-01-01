package me.zuogeren.slimefunhelperplus.module.custommodel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.crypto.YsmCrypt;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.YSMBinaryDeserializer;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ModelRuntime;
import me.zuogeren.slimefunhelperplus.module.custommodel.texture.ModelTexture;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * 本地自定义模型的生命周期管理（加载、解密、反序列化、贴图注册与 {@link ModelRuntime} 切换）。
 * 通过递增版本号丢弃过期异步加载结果，避免快速切换时覆盖新模型。
 */
public final class CustomModelManager {

    private static final AtomicInteger VERSION = new AtomicInteger();

    private static volatile ModelRuntime runtime;
    /** 第一人称手臂（{@code mainEntity.armModel}）；模型没有手部几何时是 null。 */
    private static volatile ModelRuntime armRuntime;
    /**
     * 动作预览页专用实例：与世界实例隔离，避免预览动作推进世界玩家的物理与控制器状态；
     * 预览期间 {@link #runtime()} 返回该实例，世界渲染仍通过 {@link #worldRuntime()} 读取世界实例。
     */
    private static volatile ModelRuntime previewRuntime;
    /** 已解析模型的元信息：文件 → {作者, tips}；只有加载过的模型才有，卡片 tooltip 用。 */
    private static volatile Map<String, String[]> metadata = Map.of();
    private static volatile String loadedFile = "";
    /** 轮盘选择：服装预设与额外动作各记一份；空串 = 没选（新模型自动用默认服装）。 */
    private static volatile String selectedVariant = "";
    private static volatile String selectedExtra = "";
    /** 当前模型里可切换的贴图（声明顺序）；切换时按需注册，不把每张都传上显存。 */
    private static volatile Map<String, RawYsmModel.RawTexture> textureSources = Map.of();
    private static volatile String activeTexture = "";
    /** 换贴图要重建 runtime，这里留住重建所需的模型与构建参数。 */
    private static volatile RawYsmModel loadedModel;
    /** 轮盘分组：额外动作键 → 分类名（{@code properties.extraAnimationClassifies}）；没有分类的模型为空表。 */
    private static volatile Map<String, String> extraCategories = Map.of();

    /** 根菜单直接列出的动作键（与 {@code extraAnimationClassify} 子菜单区分，避免被分类吞掉）。 */
    private static volatile Set<String> rootExtraKeys = Set.of();
    /** 未参与动画的部件（舞台道具/额外角色）一律隐藏：它们没有基础动画，画出来只会僵在原地。 */
    private static final boolean HIDE_UNREFERENCED = true;

    /** 当前页卡片预览实例（文件 → 独立 runtime），翻页时仅保留当前页以控内存。 */
    private static final Map<String, ModelRuntime> cardRuntimes = new LinkedHashMap<>();
    /** 文件 → 卡片预览渲染状态编号；实例存活期间保持不变，丢弃实例时同步清理。 */
    private static final Map<String, Integer> cardIds = new HashMap<>();
    /** 卡片预览的渲染状态编号 → runtime。出图入口（实体提交 mixin）只拿得到渲染状态，靠它认领实例。 */
    private static final Map<Integer, ModelRuntime> cardByStateId = new HashMap<>();
    /** 后台线程已建好几何并解好像素的卡片，渲染线程取走上传 GPU 纹理后即移除。 */
    private static final Map<String, PreparedCard> cardPrepared = new ConcurrentHashMap<>();
    /** 解析失败的卡片：记下来免得每帧重试同一个坏文件。 */
    private static final Set<String> cardFailed = ConcurrentHashMap.newKeySet();
    /** 卡片整体被丢弃的标记（选择页关闭或模块停用时置位），供选择页清理其缓存的渲染状态。 */
    private static volatile boolean cardsDropped;
    /** 正在后台解析的文件：快速翻页时同一页会被反复请求，靠它去重，避免线程堆积。 */
    private static final Set<String> cardParsing = ConcurrentHashMap.newKeySet();
    /** 后台线程备好的一张卡片：几何 + 已解码的贴图。 */
    private record PreparedCard(ModelRuntime runtime, ModelTexture.Prepared texture) {}

    /** 卡片预览用的合成实体编号：负数，不会与真实实体撞号。 */
    private static final int CARD_STATE_BASE = -100000;
    private static int cardIdSeq;
    /** 每帧最多在渲染线程上传的卡片贴图数，避免一页大图同帧上传导致掉帧。 */
    private static final int CARD_BUILD_PER_FRAME = 2;
    private static int cardBuildBudget;

    private static final String NO_EXTRA = "__none__";

    private CustomModelManager() {}

    public static ModelRuntime runtime() {
        ModelRuntime preview = previewRuntime;
        return preview != null ? preview : runtime;
    }

    /** 返回世界玩家使用的模型实例；预览页打开时由提交 mixin 按 {@code CameraRenderState} 与 {@link #runtime()} 区分。 */
    public static ModelRuntime worldRuntime() {
        return runtime;
    }

    public static ModelRuntime armRuntime() {
        return armRuntime;
    }

    /** 预览实例是否就绪；没就绪时预览页不该把动作落到世界实例上。 */
    public static boolean previewActive() {
        return previewRuntime != null;
    }

    /** 在渲染线程为预览页构建独立实例，复制当前模型外观与服装预设，动作留空。 */
    public static void beginPreview() {
        if (previewRuntime != null) {
            return;
        }
        RawYsmModel model = loadedModel;
        ModelRuntime world = runtime;
        if (model == null || world == null) {
            return;
        }
        ModelRuntime built = ModelRuntime.build(model, world.texture(), HIDE_UNREFERENCED);
        if (built == null) {
            return;
        }
        built.setVariant(world.activeVariantKey());
        if (built.activeVariantKey().isEmpty()) {
            built.setVariant(built.defaultVariantKey());
        }
        previewRuntime = built;
    }

    /** 预览页关闭：丢掉预览实例，世界实例的状态自始至终没被推进过。 */
    public static void endPreview() {
        ModelRuntime preview = previewRuntime;
        previewRuntime = null;
        if (preview != null) {
            preview.release();
        }
    }

    /**
     * 获取卡片预览的渲染状态编号；未就绪或超过每帧预算（{@link #CARD_BUILD_PER_FRAME}）时返回占位值。
     * 须在渲染线程调用（涉及 GPU 纹理上传）。
     */
    public static int cardStateId(String file) {
        if (file == null || file.isEmpty()) {
            return CARD_STATE_BASE - 1;
        }
        if (cardRuntimes.containsKey(file)) {
            return cardIds.get(file);
        }
        // 没准备好就不占预算：预算只该花在真正要上传的那几张上
        if (cardBuildBudget <= 0 || !cardPrepared.containsKey(file)) {
            return CARD_STATE_BASE - 1;
        }
        cardBuildBudget--;
        ModelRuntime built = takePreparedCard(file);
        if (built == null) {
            return CARD_STATE_BASE - 1;
        }
        Integer known = cardIds.get(file);
        int id = known != null ? known : CARD_STATE_BASE - (cardIdSeq++);
        cardIds.put(file, id);
        cardRuntimes.put(file, built);
        cardByStateId.put(id, built);
        return id;
    }

    /** 出图入口按渲染状态编号认领卡片实例；不是卡片预览时返回 {@code null}。 */
    public static ModelRuntime cardRuntime(int stateId) {
        return cardByStateId.get(stateId);
    }

    /** 每帧绘制卡片前重置上传预算，使新页卡片分帧补齐而不卡顿。 */
    public static void beginCardFrame() {
        cardBuildBudget = CARD_BUILD_PER_FRAME;
    }

    /** 后台线程预建一页卡片（解密、反序列化、建几何、解码贴图），渲染线程仅负责 GPU 纹理上传。 */
    public static void prebuildCards(List<String> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        List<String> pending = new ArrayList<>();
        for (String file : files) {
            if (file == null || file.isEmpty() || cardRuntimes.containsKey(file)
                    || cardPrepared.containsKey(file) || cardFailed.contains(file)) {
                continue;
            }
            // 已经在解析的跳过：连续翻页会把同一页反复丢进来，不去重就是一堆线程各解析一遍
            if (cardParsing.add(file)) {
                pending.add(file);
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        Thread thread = new Thread(() -> {
            for (String file : pending) {
                try {
                    PreparedCard prepared = prepareCard(file);
                    if (prepared != null) {
                        // 只碰 cardPrepared（ConcurrentHashMap）：cardRuntimes 归渲染线程所有，
                        // 后台线程读它属于跨线程访问非线程安全容器。重复准备由 putIfAbsent 兜住，
                        // 输掉的那份像素要自己关掉，否则每次翻页都漏一张 NativeImage。
                        PreparedCard existing = cardPrepared.putIfAbsent(file, prepared);
                        if (existing != null && prepared.texture() != null) {
                            prepared.texture().image().close();
                        }
                    } else {
                        cardFailed.add(file);
                    }
                } catch (Throwable throwable) {
                    cardFailed.add(file);
                    CustomModelModule.logDebug("[SFH+] 卡片预解析失败 " + file + ": " + throwable);
                } finally {
                    cardParsing.remove(file);
                }
            }
        }, "SFH+ card prebuild");
        thread.setDaemon(true);
        thread.start();
    }

    /** 后台线程读取、解密并反序列化单个模型文件。 */
    private static RawYsmModel parseCardModel(String file) throws Exception {
        Path dir = FabricLoader.getInstance().getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("models");
        byte[] clear = YsmCrypt.decryptYsmFile(Files.readAllBytes(dir.resolve(file)));
        try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(clear)) {
            return deserializer.deserialize();
        }
    }

    /** 释放全部卡片实例及卡片专用贴图缓存（选择页关闭或模块停用时调用）。 */
    public static void dropCards() {
        for (ModelRuntime runtime : cardRuntimes.values()) {
            runtime.release();
        }
        cardRuntimes.clear();
        cardByStateId.clear();
        cardIds.clear();
        for (PreparedCard prepared : cardPrepared.values()) {
            if (prepared.texture() != null) {
                prepared.texture().image().close();
            }
        }
        cardPrepared.clear();
        cardFailed.clear();
        cardParsing.clear();
        // 卡片贴图有自己的缓存，世界模型换图不会动它们；这里才是它们该被释放的地方
        ModelTexture.releaseCards();
        cardsDropped = true;
    }

    /** 消费一次「卡片已被丢弃」标记，供选择页在需要时重建当前页。 */
    public static boolean consumeCardsDropped() {
        if (!cardsDropped) {
            return false;
        }
        cardsDropped = false;
        return true;
    }

    /** 翻页时仅保留当前页文件的卡片实例与预解缓存，释放其余页以控内存。 */
    public static void retainCards(Set<String> keep) {
        cardBuildBudget = CARD_BUILD_PER_FRAME;
        // 预解析缓存先裁：即使当前页还没建出实例（cardRuntimes 为空）也要裁，
        // 否则翻走的那一页模型会一直留在内存里
        for (String file : new ArrayList<>(cardPrepared.keySet())) {
            if (!keep.contains(file)) {
                PreparedCard dropped = cardPrepared.remove(file);
                if (dropped != null && dropped.texture() != null) {
                    dropped.texture().image().close();
                }
            }
        }
        cardFailed.retainAll(keep);
        if (cardRuntimes.isEmpty()) {
            return;
        }
        List<String> stale = new ArrayList<>();
        for (String file : cardRuntimes.keySet()) {
            if (!keep.contains(file)) {
                stale.add(file);
            }
        }
        for (String file : stale) {
            ModelRuntime dropped = cardRuntimes.remove(file);
            if (dropped != null) {
                dropped.release();
            }
            cardIds.remove(file);
        }
        cardByStateId.clear();
        for (Map.Entry<String, ModelRuntime> entry : cardRuntimes.entrySet()) {
            cardByStateId.put(cardIds.get(entry.getKey()), entry.getValue());
        }
    }

    /**
     * 后台线程准备单张卡片（解密、反序列化、建几何与 CPU 解码贴图），不触碰世界模型状态；
     * GPU 纹理上传留给渲染线程的 {@link #takePreparedCard}。
     */
    private static PreparedCard prepareCard(String file) throws Exception {
        RawYsmModel model = parseCardModel(file);
        if (model == null) {
            return null;
        }
        ModelCatalog.putDisplayName(file, model.metadata == null ? null : model.metadata.name);
        rememberMetadata(file, model.metadata);
        Map<String, RawYsmModel.RawTexture> textures = collectTextures(model);
        ModelTexture.Prepared texture = ModelTexture.prepare(textures.get(pickDefaultTextureName(model, textures)));
        // 贴图留空：占位图也要注册 GPU 纹理，后台线程碰不得；由 takePreparedCard 在渲染线程绑上
        ModelRuntime built = ModelRuntime.buildCard(model, null, HIDE_UNREFERENCED);
        if (built == null) {
            if (texture != null) {
                texture.image().close();
            }
            return null;
        }
        built.setVariant(built.defaultVariantKey());
        return new PreparedCard(built, texture);
    }

    /** 渲染线程取出后台备好的卡片并上传绑定贴图；未就绪时返回 {@code null}。 */
    private static ModelRuntime takePreparedCard(String file) {
        PreparedCard prepared = cardPrepared.remove(file);
        if (prepared == null) {
            return null;
        }
        Identifier textureId = ModelTexture.registerPrepared(prepared.texture());
        if (textureId == null) {
            textureId = ModelTexture.placeholder();
        }
        ModelRuntime built = prepared.runtime();
        built.bindTexture(textureId);
        return built;
    }

    /** 已解析模型的 {作者, tips}；没加载过这个模型时返回 {@code null}。 */
    public static String[] metadataOf(String file) {
        return file == null ? null : metadata.get(file);
    }

    public static String loadedFile() {
        return loadedFile;
    }

    public static String selectedExtra() {
        return selectedExtra;
    }

    /** 轮盘分组表（动作键 → 分类名）；空表表示这个模型没有分类，轮盘按平铺显示。 */
    public static Map<String, String> extraCategories() {
        return extraCategories;
    }

    /** 根菜单里直接列出的动作键；轮盘据此决定哪些动作留在根目录。 */
    public static Set<String> rootExtraKeys() {
        return rootExtraKeys;
    }

    /** 轮盘点一条：同一项再点一次取消；服装与动作各自独立。 */
    public static void selectExtra(String key) {
        ModelRuntime current = runtime;
        if (current == null) {
            return;
        }
        if (key == null || key.isEmpty() || NO_EXTRA.equals(key)) {
            current.clearAll();
        } else {
            current.toggle(key);
        }
        selectedVariant = current.activeVariantKey();
        selectedExtra = current.activeExtraKey();
        CustomModelModule.logDebug("[SFH+] 轮盘选择: 服装=" + (selectedVariant.isEmpty() ? "默认" : selectedVariant)
                + " 动作=" + (selectedExtra.isEmpty() ? "无" : selectedExtra));
    }

    public static void reloadAsync(String fileName) {
        int version = VERSION.incrementAndGet();
        Thread thread = new Thread(() -> reload(fileName, version), "SFH+ model load");
        thread.setDaemon(true);
        thread.start();
    }

    public static void clear() {
        VERSION.incrementAndGet();
        // 贴图是 GPU 资源，Identifier 被丢弃不会让 TextureManager 回收它
        ModelTexture.releaseAll();
        dropCards();
        runtime = null;
        armRuntime = null;
        ModelRuntime preview = previewRuntime;
        previewRuntime = null;
        if (preview != null) {
            preview.release();
        }
        loadedFile = "";
        selectedVariant = "";
        selectedExtra = "";
        textureSources = Map.of();
        extraCategories = Map.of();
        activeTexture = "";
        loadedModel = null;
    }

    /**
     * 配置里的模型路径可能被用户写成带引号的绝对路径，直接喂给 Path 会抛 InvalidPathException。
     * 这里统一去掉首尾空白与成对引号。
     */
    private static String normalizeModelPath(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.length() >= 2) {
            char first = text.charAt(0);
            char last = text.charAt(text.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                text = text.substring(1, text.length() - 1).trim();
            }
        }
        return text;
    }

    private static void reload(String rawFileName, int version) {
        final String fileName = normalizeModelPath(rawFileName);
        if (fileName.isBlank()) {
            if (VERSION.get() == version) {
                runtime = null;
                loadedFile = "";
                textureSources = Map.of();
                extraCategories = Map.of();
                activeTexture = "";
                loadedModel = null;
            }
            return;
        }
        try {
            Path dir = FabricLoader.getInstance().getConfigDir()
                    .resolve("slimefunhelper-plus")
                    .resolve("models");
            Path file = dir.resolve(fileName);
            byte[] clear = YsmCrypt.decryptYsmFile(Files.readAllBytes(file));
            RawYsmModel model;
            try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(clear)) {
                model = deserializer.deserialize();
            }
            // 显示名只有解析之后才知道：扫描阶段只有文件名，这里回填给界面用
            ModelCatalog.putDisplayName(fileName, model.metadata == null ? null : model.metadata.name);
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return;
            }
            // 贴图注册与 DynamicTexture 上传必须在渲染线程，且要等 GPU 设备初始化完成
            minecraft.execute(() -> apply(model, fileName, version));
        } catch (Throwable throwable) {
            if (VERSION.get() == version) {
                runtime = null;
                armRuntime = null;
                loadedFile = "";
                textureSources = Map.of();
                extraCategories = Map.of();
                activeTexture = "";
                loadedModel = null;
            }
            CustomModelModule.logDebug("[SFH+] 模型加载异常 " + fileName + ": " + throwable);
        }
    }

    private static void apply(RawYsmModel model, String fileName, int version) {
        if (VERSION.get() != version) {
            return;
        }
        Map<String, String> categories = mergeClassifiedExtras(model);
        Map<String, RawYsmModel.RawTexture> textures = collectTextures(model);
        String defaultName = pickDefaultTextureName(model, textures);
        // 先释放旧模型的贴图再注册新的：反过来的话 releaseAll 会把刚注册的那张一起释放掉，
        // 渲染时拿到的是已释放的 Identifier，整模型变成 missing texture。
        ModelTexture.releaseAll();
        // 卡片贴图在 CARD_CACHE 里，不受 releaseAll 影响，换模型不必重建卡片
        Identifier textureId = ModelTexture.register(textures.get(defaultName));
        if (textureId == null) {
            // 贴图注册失败（GPU 未就绪等）不该连几何一起丢：占位图至少让模型能画出来
            textureId = ModelTexture.placeholder();
        }
        // 未参与动画的部件（舞台道具/额外角色）一律隐藏：它们没有基础动画，画出来只会僵在原地
        ModelRuntime loaded = textureId == null ? null : ModelRuntime.build(model, textureId, true);
        if (VERSION.get() != version) {
            return;
        }
        // 换模型时先释放旧实例的音效（ogg 字节最大 64MB/模型），再换引用
        ModelRuntime previous = runtime;
        ModelRuntime previousArm = armRuntime;
        runtime = loaded;
        armRuntime = textureId == null ? null : ModelRuntime.buildArm(model, textureId);
        if (previous != null) {
            previous.release();
        }
        if (previousArm != null) {
            previousArm.release();
        }
        loadedFile = loaded == null ? "" : fileName;
        loadedModel = loaded == null ? null : model;
        rememberMetadata(fileName, model.metadata);
        textureSources = loaded == null ? Map.of() : textures;
        extraCategories = loaded == null ? Map.of() : categories;
        activeTexture = loaded == null ? "" : defaultName;
        // 换模型会释放旧贴图，预览实例持有的那张随之失效：丢掉它，预览页下一帧按新模型重建
        ModelRuntime stalePreview = previewRuntime;
        previewRuntime = null;
        if (stalePreview != null) {
            stalePreview.release();
        }
        if (loaded == null) {
            CustomModelModule.logDebug("[SFH+] 模型加载失败（几何为空或贴图不可用）: " + fileName);
        } else {
            applyExtraSelection(loaded);
            CustomModelModule.logDebug("[SFH+] 模型已加载 " + fileName + " bones=" + loaded.boneCount()
                    + " arm=" + (armRuntime == null ? "-" : armRuntime.boneCount())
                    + " variant=" + (loaded.activeVariantKey().isEmpty() ? "-" : loaded.activeVariantKey())
                    + " extra=" + (loaded.activeExtraKey().isEmpty() ? "-" : loaded.activeExtraKey())
                    + " texture=" + activeTexture + "@" + textureId);
        }
    }

    /**
     * 将 {@code extraAnimationClassifies} 合并进 {@code extraAnimations} 并返回「动作键 → 分类名」。
     * 分类动作插在对应 {@code #分类} 标记后以保持菜单顺序；{@code #} 标记本身不在轮盘列出。
     */
    private static Map<String, String> mergeClassifiedExtras(RawYsmModel model) {
        if (model.properties == null) {
            return Map.of();
        }
        Map<String, String> extras = model.properties.extraAnimations;
        if (extras == null) {
            extras = new LinkedHashMap<>();
        }
        // 轮盘直接画 label，作者留空的会画成一格空白：先补成可读名，键序不变
        Map<String, String> labeled = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : extras.entrySet()) {
            labeled.put(entry.getKey(), labelOf(entry.getKey(), entry.getValue()));
        }
        // 根菜单成员要在并分类之前记下来：并完之后分不清哪些是作者直接列的
        Set<String> rootKeys = new LinkedHashSet<>();
        for (String key : labeled.keySet()) {
            if (key != null && !key.startsWith("#")) {
                rootKeys.add(key);
            }
        }
        rootExtraKeys = Set.copyOf(rootKeys);
        if (labeled.isEmpty()) {
            // 没有菜单的模型，轮盘会把 animType==3 的动画全列出来；先补上可读名，
            // 否则那一页是一排 extra0~extra7
            fillUnnamedExtras(model, labeled);
            // 兜底列出的全部算根菜单成员
            rootExtraKeys = Set.copyOf(labeled.keySet());
        }
        model.properties.extraAnimations = labeled;
        if (model.properties.extraAnimationClassifies == null
                || model.properties.extraAnimationClassifies.isEmpty()) {
            return Map.of();
        }
        Map<String, RawYsmModel.ExtraAnimationClassify> byId = new LinkedHashMap<>();
        for (RawYsmModel.ExtraAnimationClassify classify : model.properties.extraAnimationClassifies) {
            if (classify == null || classify.extras == null || classify.extras.isEmpty()) {
                continue;
            }
            String id = classify.id == null ? "" : classify.id.trim();
            if (!id.isEmpty()) {
                byId.putIfAbsent(id, classify);
            }
        }
        if (byId.isEmpty()) {
            return Map.of();
        }
        Map<String, String> categories = new LinkedHashMap<>();
        Map<String, String> merged = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : labeled.entrySet()) {
            merged.put(entry.getKey(), entry.getValue());
            String key = entry.getKey();
            if (key == null || !key.startsWith("#")) {
                continue;
            }
            RawYsmModel.ExtraAnimationClassify classify = byId.get(key.substring(1));
            if (classify != null) {
                appendClassified(merged, categories, classify, groupNameOf(entry.getValue(), key.substring(1)));
            }
        }
        // 分类只在根菜单写了对应的 #id 标记时才成立：SPM 的 extraAnimation 是根菜单、
        // extraAnimationClassify 只是子菜单表（UnifiedRouletteScreen:122-137），没有标记就没有入口，
        // 那个分类整组不出现。作者写了 id 却忘了在根菜单留标记时，补入口等于凭空多一个目录。
        model.properties.extraAnimations = merged;
        return Map.copyOf(categories);
    }

    /** 无 {@code extraAnimations} 菜单时，按 {@code animType==3} 顺序收集全部动画键供 {@link #labelOf} 处理。 */
    private static void fillUnnamedExtras(RawYsmModel model, Map<String, String> out) {
        if (model.mainEntity == null || model.mainEntity.animationFiles == null) {
            return;
        }
        for (RawYsmModel.RawAnimationFile file : model.mainEntity.animationFiles.values()) {
            if (file == null || file.animations == null || file.animType != 3) {
                continue;
            }
            for (String name : file.animations.keySet()) {
                out.putIfAbsent(name, labelOf(name, ""));
            }
        }
    }

    /** 轮盘标签：优先用作者声明的标签，留空时直接显示原始 key（与 YSM 菜单一致）。 */
    private static String labelOf(String key, String label) {
        if (label != null && !label.isBlank()) {
            return label;
        }
        return key == null ? "" : key;
    }

    private static void appendClassified(Map<String, String> merged, Map<String, String> categories,
            RawYsmModel.ExtraAnimationClassify classify, String group) {
        // 分类成员同样可能没名字（作者只把它当配置动画），标签规则与根菜单一致
        for (Map.Entry<String, String> member : classify.extras.entrySet()) {
            String key = member.getKey();
            if (key == null || key.isEmpty() || key.startsWith("#")) {
                continue;
            }
            merged.putIfAbsent(key, labelOf(key, member.getValue()));
            // 同一个动作出现在多个分类里时以先声明的为准：作者按菜单顺序写，后面的多半是复制残留
            categories.putIfAbsent(key, group);
        }
    }

    /**
     * 分类的显示名：优先用根菜单里 {@code #分类} 标记的标签（作者给玩家看的名字），
     * 标记不存在或标签本身还是个 {@code #} 标记时退回分类 id。
     */
    private static String groupNameOf(String markerLabel, String id) {
        if (markerLabel != null) {
            String text = ModelCatalog.stripFormatting(markerLabel).trim();
            if (!text.isEmpty() && !text.startsWith("#")) {
                return text;
            }
        }
        return id;
    }

    /** 切换模型后应用默认服装预设并清空额外动作（不同模型动作键互不兼容）。 */
    private static void applyExtraSelection(ModelRuntime target) {
        target.setVariant(target.defaultVariantKey());
        selectedVariant = target.activeVariantKey();
        selectedExtra = "";
    }

    /** 按文件缓存模型的作者与 tips，供卡片 tooltip 读取。 */
    private static void rememberMetadata(String file, RawYsmModel.RawMetadata meta) {
        if (file == null || file.isEmpty() || meta == null) {
            return;
        }
        StringBuilder authors = new StringBuilder();
        if (meta.authors != null) {
            for (RawYsmModel.RawMetadata.Author author : meta.authors) {
                if (author == null || author.name == null || author.name.isBlank()) {
                    continue;
                }
                if (authors.length() > 0) {
                    authors.append(" / ");
                }
                authors.append(ModelCatalog.stripFormatting(author.name).trim());
            }
        }
        String tips = meta.tips == null ? "" : ModelCatalog.stripFormatting(meta.tips).trim();
        Map<String, String[]> next = new HashMap<>(metadata);
        next.put(file, new String[]{authors.toString(), tips});
        metadata = Map.copyOf(next);
    }

    /** 模型里所有带数据的贴图，保持声明顺序（切换列表与默认值都按这个顺序）。 */
    private static Map<String, RawYsmModel.RawTexture> collectTextures(RawYsmModel model) {
        Map<String, RawYsmModel.RawTexture> textures = new LinkedHashMap<>();
        if (model.mainEntity == null || model.mainEntity.textures == null) {
            return textures;
        }
        for (Map.Entry<String, RawYsmModel.RawTexture> entry : model.mainEntity.textures.entrySet()) {
            RawYsmModel.RawTexture texture = entry.getValue();
            if (texture == null || texture.data == null || texture.data.length == 0) {
                continue;
            }
            textures.put(entry.getKey(), texture);
        }
        return textures;
    }

    /**
     * 默认贴图取 {@code properties.defaultTexture}（作者在模型里指定的那张），
     * 它不存在或没数据时才退回第一张 —— 与 SPM 的 ModelAssemblyFactory 同一条规则。
     */
    private static String pickDefaultTextureName(RawYsmModel model, Map<String, RawYsmModel.RawTexture> textures) {
        if (textures.isEmpty()) {
            return "";
        }
        String declared = model.properties == null ? null : model.properties.defaultTexture;
        if (declared != null && textures.containsKey(declared)) {
            return declared;
        }
        return textures.keySet().iterator().next();
    }

    /** 可切换的贴图名（声明顺序）；没有模型时为空。 */
    public static List<String> textureNames() {
        return List.copyOf(textureSources.keySet());
    }

    public static String activeTexture() {
        return activeTexture;
    }

    /**
     * 在渲染线程切换贴图并重建主模型与手臂 runtime；贴图不存在或与当前相同时直接返回。
     */
    public static void selectTexture(String name) {
        RawYsmModel model = loadedModel;
        Map<String, RawYsmModel.RawTexture> textures = textureSources;
        if (model == null || name == null || name.equals(activeTexture) || !textures.containsKey(name)) {
            return;
        }
        Identifier textureId = ModelTexture.register(textures.get(name));
        if (textureId == null) {
            CustomModelModule.logDebug("[SFH+] 贴图切换失败（无法注册）: " + name);
            return;
        }
        ModelRuntime rebuilt = ModelRuntime.build(model, textureId, HIDE_UNREFERENCED);
        if (rebuilt == null) {
            CustomModelModule.logDebug("[SFH+] 贴图切换失败（几何为空）: " + name);
            return;
        }
        // 旧 runtime 持有音效句柄，换图后要显式释放；旧贴图同理（新贴图已注册好，此时释放不会误伤）
        ModelRuntime previous = runtime;
        ModelRuntime previousArm = armRuntime;
        ModelTexture.release(activeTexture);
        runtime = rebuilt;
        armRuntime = ModelRuntime.buildArm(model, textureId);
        if (previous != null) {
            previous.release();
        }
        if (previousArm != null) {
            previousArm.release();
        }
        activeTexture = name;
        // 重建出来的 runtime 是全新的，服装/动作选择要按这个模型重新接上
        applyExtraSelection(rebuilt);
        CustomModelModule.logDebug("[SFH+] 贴图已切换: " + name + " texture=" + textureId);
    }
}
