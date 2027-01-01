package me.zuogeren.slimefunhelperplus.module.custommodel.texture;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.format.ysm.RawYsmModel;
import net.minecraft.client.Minecraft;
//#if MC >= 260400
//$$ import net.minecraft.client.renderer.texture.ExternalTextureProvider;
//$$ import net.minecraft.client.renderer.texture.TextureResources;
//#else
import net.minecraft.client.renderer.texture.DynamicTexture;
//#endif
import net.minecraft.resources.Identifier;
import rip.ysm.imagestream.avif.AvifDecoder;
import rip.ysm.imagestream.webp.WebpDecoder;

/**
 * 把 YSM 模型内嵌贴图字节注册为游戏纹理：裸 RGBA 与 PNG/JPEG/BMP 走 {@link NativeImage}，
 * WebP/AVIF 走 ImageStream；解码失败时退回占位图以免阻断几何构建。
 */
public final class ModelTexture {

    private static final Map<String, Identifier> CACHE = new ConcurrentHashMap<>();

    /** 后台线程解好的贴图：像素已就绪，只差在渲染线程建 GPU 纹理。 */
    public record Prepared(String key, NativeImage image) {}

    /** 卡片预览专用贴图缓存：与 {@link #CACHE} 隔离，避免换模型 {@link #releaseAll()} 时失效；关闭选择页时由 {@link #releaseCards()} 释放。 */
    private static final Map<String, Identifier> CARD_CACHE = new ConcurrentHashMap<>();

    /** 卡片贴图的 Identifier 前缀：与世界模型的 {@code custommodel/} 分开，两者才不会互相覆盖。 */
    private static final String CARD_PATH = "custommodel/card/";

    /** 卡片底图/前景图单独缓存：它们是卡片装饰，不随模型贴图的 {@link #releaseAll()} 释放。 */
    private static final Map<String, Identifier> GUI_CACHE = new ConcurrentHashMap<>();

    /** 占位图边长：够看出「这张贴图没解出来」，又不占显存。 */
    private static final int PLACEHOLDER_SIZE = 16;

    //#if MC >= 260400
    //$$ private static final Map<Identifier, TextureResources> GPU_RESOURCES = new ConcurrentHashMap<>();
    //$$ private static final Map<Identifier, Boolean> TRANSLUCENT_BY_ID = new ConcurrentHashMap<>();
    //$$
    //$$ public static boolean hasTranslucentPixels(Identifier id) {
    //$$     return id != null && Boolean.TRUE.equals(TRANSLUCENT_BY_ID.get(id));
    //$$ }
    //$$
    //$$ private static boolean scanTranslucentPixels(NativeImage image) {
    //$$     int width = image.getWidth();
    //$$     int height = image.getHeight();
    //$$     for (int y = 0; y < height; y++) {
    //$$         for (int x = 0; x < width; x++) {
    //$$             int alpha = image.getPixel(x, y) >>> 24;
    //$$             if (alpha != 0 && alpha != 255) {
    //$$                 return true;
    //$$             }
    //$$         }
    //$$     }
    //$$     return false;
    //$$ }
    //$$
    //$$ private static void releaseGpuResource(Identifier id) {
    //$$     TRANSLUCENT_BY_ID.remove(id);
    //$$     TextureResources res = GPU_RESOURCES.remove(id);
    //$$     if (res != null) {
    //$$         res.close();
    //$$     }
    //$$ }
    //#endif

    private static volatile Identifier placeholder;

    private ModelTexture() {}

    public static Identifier register(RawYsmModel.RawTexture texture) {
        if (texture == null) {
            return null;
        }
        String cacheKey = keyOf(texture);
        return CACHE.computeIfAbsent(cacheKey, ignored -> load(texture, cacheKey));
    }

    /** 贴图的缓存键：优先用模型里记的 hash，没有就按字节算。 */
    private static String keyOf(RawYsmModel.RawTexture texture) {
        String key = texture.hash;
        if (key == null || key.isBlank()) {
            key = Integer.toHexString(texture.data == null ? 0 : Arrays.hashCode(texture.data));
        }
        return key;
    }

    /** 后台线程纯 CPU 预解码为 {@link NativeImage}，留到渲染线程再上传 GPU 纹理。 */
    public static Prepared prepare(RawYsmModel.RawTexture texture) {
        if (texture == null) {
            return null;
        }
        String key = keyOf(texture);
        NativeImage image = decode(texture, key);
        return image == null ? null : new Prepared(key, image);
    }

    /** 渲染线程上传预解码像素到卡片缓存；同 key 已存在时复用并关闭多余的 {@link NativeImage}。 */
    public static Identifier registerPrepared(Prepared prepared) {
        if (prepared == null || prepared.image() == null) {
            return null;
        }
        Identifier existing = CARD_CACHE.get(prepared.key());
        if (existing != null) {
            prepared.image().close();
            return existing;
        }
        Identifier id = registerImage(prepared.image(), prepared.key(), CARD_PATH);
        if (id == null) {
            prepared.image().close();
            return null;
        }
        CARD_CACHE.put(prepared.key(), id);
        return id;
    }

    /** 释放全部卡片贴图；选择页关闭时调用。 */
    public static void releaseCards() {
        for (String key : new java.util.ArrayList<>(CARD_CACHE.keySet())) {
            Identifier id = CARD_CACHE.remove(key);
            if (id == null) {
                continue;
            }
            try {
                Minecraft.getInstance().getTextureManager().release(id);
                //#if MC >= 260400
                //$$ releaseGpuResource(id);
                //#endif
            } catch (Throwable throwable) {
                CustomModelModule.logDebug("[SFH+] 卡片贴图释放失败 key=" + key + ": " + throwable);
            }
        }
    }

    /** 在渲染线程释放全部已注册模型贴图（不含跨模型复用的占位图），避免换模型时显存泄漏。 */
    public static void releaseAll() {
        // 先拷一份 key：release 会从 CACHE 里删，边遍历边删会漏掉一部分贴图
        for (String key : new java.util.ArrayList<>(CACHE.keySet())) {
            release(key);
        }
    }

    /** 释放单张贴图；key 不在缓存里时什么也不做。 */
    public static void release(String key) {
        Identifier id = CACHE.remove(key);
        if (id == null) {
            return;
        }
        try {
            Minecraft.getInstance().getTextureManager().release(id);
            //#if MC >= 260400
            //$$ releaseGpuResource(id);
            //#endif
        } catch (Throwable throwable) {
            CustomModelModule.logDebug("[SFH+] 贴图释放失败 key=" + key + ": " + throwable);
        }
    }

    /** 注册模型内嵌的 GUI 底图/前景图；独立于 {@link #CACHE}，不随换模型释放，key 含 role 避免撞车。 */
    public static Identifier registerGuiImage(RawYsmModel.RawImage image, String role) {
        if (image == null || image.data == null || image.data.length == 0) {
            return null;
        }
        String key = "gui-" + role + "-" + (image.name == null ? "" : image.name)
                + "-" + Integer.toHexString(Arrays.hashCode(image.data));
        return GUI_CACHE.computeIfAbsent(key, ignored -> {
            NativeImage decoded = decodeImageBytes(image.data, image.width, image.height, image.format, key);
            return decoded == null ? null : registerImage(decoded, key);
        });
    }

    /** 模型一张贴图都没有时用的占位图；同一个 Identifier 复用，避免每次加载都注册新纹理。 */
    public static Identifier placeholder() {
        Identifier cached = placeholder;
        if (cached != null) {
            return cached;
        }
        synchronized (ModelTexture.class) {
            if (placeholder == null) {
                // 固定 key 而不是走 hash 缓存：占位图与任何真实贴图都不该共用 Identifier
                placeholder = registerImage(placeholderImage(), "placeholder");
            }
            return placeholder;
        }
    }

    private static Identifier load(RawYsmModel.RawTexture texture, String key) {
        return registerImage(decode(texture, key), key);
    }

    private static Identifier registerImage(NativeImage image, String key) {
        return registerImage(image, key, "custommodel/");
    }

    /**
     * 按 {@code pathPrefix} 注册纹理；卡片与世界模型使用不同前缀，防止同 key 相互覆盖或被 {@link #releaseAll()} 误删。
     */
    private static Identifier registerImage(NativeImage image, String key, String pathPrefix) {
        try {
            Identifier id = Identifier.fromNamespaceAndPath("slimefunhelperplus", pathPrefix + key);
            //#if MC >= 260400
            //$$ boolean translucent = scanTranslucentPixels(image);
            //$$ TextureResources resources = TextureResources.from2dImage(() -> "sfh-model-" + key, image);
            //$$ image.close();
            //$$ Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(resources));
            //$$ TextureResources prev = GPU_RESOURCES.put(id, resources);
            //$$ if (prev != null && prev != resources) {
            //$$     prev.close();
            //$$ }
            //$$ TRANSLUCENT_BY_ID.put(id, translucent);
            //#else
            DynamicTexture dynamic = new DynamicTexture(() -> "sfh-model-" + key, image);
            Minecraft.getInstance().getTextureManager().register(id, dynamic);
            //#endif
            return id;
        } catch (Throwable throwable) {
            CustomModelModule.logDebug("[SFH+] 贴图注册失败 key=" + key + ": " + throwable);
            return null;
        }
    }

    /** 解码 {@link RawYsmModel.RawImage}（{@code format == -1} 为裸 RGBA，其余按文件头识别）；失败返回 {@code null}。 */
    private static NativeImage decodeImageBytes(byte[] data, int width, int height, int format, String key) {
        if (data == null || data.length == 0) {
            return null;
        }
        if (format == -1 && width > 0 && height > 0 && data.length >= width * height * 4) {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = (y * width + x) * 4;
                    int r = data[offset] & 0xFF;
                    int g = data[offset + 1] & 0xFF;
                    int b = data[offset + 2] & 0xFF;
                    int a = data[offset + 3] & 0xFF;
                    image.setPixelABGR(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
            return image;
        }
        String magic = magicName(data);
        if ("webp".equals(magic) || "avif".equals(magic)) {
            return decodeWithImageStream(data, magic);
        }
        try {
            return NativeImage.read(data);
        } catch (Throwable throwable) {
            CustomModelModule.logDebug("[SFH+] GUI 图解码失败 key=" + key + " magic=" + magic + ": " + throwable);
            return null;
        }
    }

    /** 解码模型贴图（{@code imageFormat == -1} 为裸 RGBA，其余按文件头分流）；失败回退占位图以保几何可渲染。 */
    private static NativeImage decode(RawYsmModel.RawTexture texture, String key) {
        if (texture.data == null || texture.data.length == 0) {
            CustomModelModule.logDebug("[SFH+] 贴图格式不支持，已用占位: format=" + texture.imageFormat
                    + " size=" + texture.width + "x" + texture.height + " magic=empty key=" + key);
            return placeholderImage();
        }
        if (texture.imageFormat == -1) {
            NativeImage raw = rawRgba(texture);
            if (raw != null) {
                return raw;
            }
        }
        // 声明的 imageFormat 可能与真实字节不符（SPM 也是按文件头重判），所以先认 magic。
        // WebP/AVIF 交给 ImageStream（纯 Java 解码器，与 SPM 同一个库）；
        // 其余交给 NativeImage，它只认 PNG/JPEG/BMP。
        String magic = magicName(texture.data);
        if ("webp".equals(magic) || "avif".equals(magic)) {
            NativeImage decoded = decodeWithImageStream(texture.data, magic);
            if (decoded != null) {
                return decoded;
            }
        } else {
            try {
                return NativeImage.read(texture.data);
            } catch (Throwable encodedFailure) {
                NativeImage raw = rawRgba(texture);
                if (raw != null) {
                    return raw;
                }
            }
        }
        CustomModelModule.logDebug("[SFH+] 贴图格式不支持，已用占位: format=" + texture.imageFormat
                + " size=" + texture.width + "x" + texture.height
                + " magic=" + magic + " key=" + key);
        return placeholderImage();
    }

    /** 通过 ImageStream 解码 WebP/AVIF 并转入 {@link NativeImage}；失败返回 {@code null}。 */
    private static NativeImage decodeWithImageStream(byte[] data, String magic) {
        try {
            BufferedImage image = "webp".equals(magic)
                    ? new WebpDecoder().read(data)
                    : new AvifDecoder().read(data);
            if (image == null) {
                return null;
            }
            int width = image.getWidth();
            int height = image.getHeight();
            NativeImage result = new NativeImage(NativeImage.Format.RGBA, width, height, false);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    result.setPixelABGR(x, y, image.getRGB(x, y));
                }
            }
            return result;
        } catch (Throwable throwable) {
            CustomModelModule.logDebug("[SFH+] " + magic + " 解码失败: " + throwable);
            return null;
        }
    }

    private static NativeImage rawRgba(RawYsmModel.RawTexture texture) {
        int width = texture.width;
        int height = texture.height;
        if (width <= 0 || height <= 0 || texture.data.length < (long) width * height * 4L) {
            return null;
        }
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int offset = (y * width + x) * 4;
                int r = texture.data[offset] & 0xFF;
                int g = texture.data[offset + 1] & 0xFF;
                int b = texture.data[offset + 2] & 0xFF;
                int a = texture.data[offset + 3] & 0xFF;
                image.setPixelABGR(x, y, (a << 24) | (b << 16) | (g << 8) | r);
            }
        }
        return image;
    }

    /** 洋红/黑棋盘：一眼能认出是占位，又不像全透明那样让模型凭空消失。 */
    private static NativeImage placeholderImage() {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, PLACEHOLDER_SIZE, PLACEHOLDER_SIZE, false);
        for (int y = 0; y < PLACEHOLDER_SIZE; y++) {
            for (int x = 0; x < PLACEHOLDER_SIZE; x++) {
                boolean magenta = (((x >> 2) + (y >> 2)) & 1) == 0;
                image.setPixelABGR(x, y, magenta ? 0xFFFF00FF : 0xFF000000);
            }
        }
        return image;
    }

    /** 按文件头认格式：声明的 imageFormat 可能与真实字节不符，日志里要能看出到底是哪种。 */
    private static String magicName(byte[] data) {
        if (data == null || data.length < 12) {
            return "unknown";
        }
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return "png";
        }
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return "jpeg";
        }
        if (data[0] == 'B' && data[1] == 'M') {
            return "bmp";
        }
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "webp";
        }
        if (data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            return "avif";
        }
        return "unknown";
    }
}
