package me.zuogeren.slimefunhelperplus.module.conflux;

import me.matl114.utils.MathUtils;
import java.util.Arrays;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * 客户端已加载区块的外边界线段缓存（世界方块坐标）。
 *
 * <p>利用相邻区块共享边出现两次互相抵消的特性提取外轮廓边，再对同直线上首尾相接的 16 格边
 * 做共线合并以减少每帧绘制次数。仅在区块集合变化时重建，内部以打包 {@code long} 判等。
 */
public final class LoadedChunkEdgeCache {
    /** 一条线段占 4 个 int：x1, z1, x2, z2 */
    private static final int STRIDE = 4;
    /** 四个方向（南 / 西 / 北 / 东），与 XaeroHelper 的 dx / dz 数组一致 */
    private static final int[] NEIGHBOUR_DX = {0, -1, 0, 1};
    private static final int[] NEIGHBOUR_DZ = {1, 0, -1, 0};
    /** 重建时边集合的预估容量系数（每条边最多出现两次） */
    private static final int EDGE_CAPACITY_FACTOR = 2;

    /** 一条边界边的长度：恒为 16 格（一个区块的边长），合并时靠它累加 */
    private static final int SEGMENT_LENGTH = 16;

    /** 上一次的区块集合（打包成 MathUtils.packInt(x, z) 的 long），只用来判等 */
    private LongSet lastChunks = new LongOpenHashSet();

    /** x1, z1, x2, z2 依次排列的线段数组，有效长度 = segmentCount * STRIDE */
    private int[] segments = new int[0];
    private int segmentCount;
    private int version;

    /**
     * 根据当前已加载区块集合刷新边界缓存；集合未变化或参数为 {@code null} 时不重建。
     *
     * @return 若本次触发了重建则返回 {@code true}
     */
    public boolean update(Iterable<? extends ChunkAccess> chunks) {
        if (chunks == null) {
            return false;
        }
        LongSet current = new LongOpenHashSet();
        for (ChunkAccess chunk : chunks) {
            if (chunk == null) {
                continue;
            }
            ChunkPos pos = chunk.getPos();
            if (pos == null) {
                continue;
            }
            // 用 record 访问器 x()/z()，不依赖 overrideList.accesswidener 对 ChunkPos.x/z 的开洞
            current.add(MathUtils.packInt(pos.x(), pos.z()));
        }
        // LongOpenHashSet 走 fastutil 的 Set 语义 equals：逐元素比较，不依赖迭代顺序
        if (current.equals(this.lastChunks)) {
            return false;
        }
        this.lastChunks = current;
        rebuild(current);
        return true;
    }

    /** 丢掉全部状态（模块卸载 / 换维度时用） */
    public void clear() {
        this.lastChunks = new LongOpenHashSet();
        this.segments = new int[0];
        this.segmentCount = 0;
        ++this.version;
    }

    /** 当前缓存里的线段数 */
    public int segmentCount() {
        return segmentCount;
    }

    /** 缓存内容的版本号，每次重建 +1（日志 / 调试用） */
    public int version() {
        return version;
    }

    public int x1(int index) {
        return segments[index * STRIDE];
    }

    public int z1(int index) {
        return segments[index * STRIDE + 1];
    }

    public int x2(int index) {
        return segments[index * STRIDE + 2];
    }

    public int z2(int index) {
        return segments[index * STRIDE + 3];
    }

    private void rebuild(LongSet chunks) {
        LongSet edges = new LongOpenHashSet(Math.max(16, chunks.size() * EDGE_CAPACITY_FACTOR));
        for (long key : chunks) {
            int chunkX = MathUtils.unpackFirst(key);
            int chunkZ = MathUtils.unpackSecond(key);
            for (int i = 0; i < NEIGHBOUR_DX.length; ++i) {
                long edge = packEdge(chunkX, chunkZ, NEIGHBOUR_DX[i], NEIGHBOUR_DZ[i]);
                // 同一个 key 第二次出现 = 两个相邻区块共享的边，抵消掉；剩下的就是边界边
                if (!edges.remove(edge)) {
                    edges.add(edge);
                }
            }
        }
        int edgeCount = edges.size();
        int[] unpacked = new int[edgeCount * STRIDE];
        int index = 0;
        for (long edge : edges) {
            index = unpackEdge(edge, unpacked, index);
        }
        // 分成两族：z 恒定的（x 走 16 格）与 x 恒定的（z 走 16 格）。
        // 每族按「直线坐标 + 区间起点」打包后排序，排完同一条直线上的边就挨在一起了。
        long[] alongX = new long[edgeCount];
        long[] alongZ = new long[edgeCount];
        int alongXCount = 0;
        int alongZCount = 0;
        for (int i = 0; i < edgeCount; ++i) {
            int x1 = unpacked[i * STRIDE];
            int z1 = unpacked[i * STRIDE + 1];
            int x2 = unpacked[i * STRIDE + 2];
            int z2 = unpacked[i * STRIDE + 3];
            if (z1 == z2) {
                alongX[alongXCount++] = packRun(z1, Math.min(x1, x2));
            } else {
                alongZ[alongZCount++] = packRun(x1, Math.min(z1, z2));
            }
        }
        Arrays.sort(alongX, 0, alongXCount);
        Arrays.sort(alongZ, 0, alongZCount);
        // 合并只会让线段变少，先按原始条数开数组，最后按实际长度截断
        int[] result = new int[(alongXCount + alongZCount) * STRIDE];
        index = appendMergedRuns(alongX, alongXCount, true, result, 0);
        index = appendMergedRuns(alongZ, alongZCount, false, result, index);
        this.segments = Arrays.copyOf(result, index);
        this.segmentCount = index / STRIDE;
        ++this.version;
    }

    /**
     * 将直线坐标（高 32 位）与区间起点（低 32 位）打包为 {@code long} 以便单次排序。
     * 起点先异或符号位 {@code 0x80000000}，使有符号 {@code long} 排序等价于先按直线、再按起点升序。
     */
    private static long packRun(int line, int start) {
        return ((long) line << 32) | ((start ^ 0x80000000L) & 0xFFFFFFFFL);
    }

    /** {@link #packRun} 的高 32 位：直线坐标 */
    private static int runLine(long packed) {
        return (int) (packed >> 32);
    }

    /** {@link #packRun} 的低 32 位：区间起点 */
    private static int runStart(long packed) {
        return (int) packed ^ 0x80000000;
    }

    /**
     * 将已排序的同族边界边合并为尽可能长的线段并写入 {@code out}（格式 {@code x1, z1, x2, z2}）。
     *
     * @param alongX {@code true} 表示 z 恒定（沿 X 方向），{@code false} 表示 x 恒定（沿 Z 方向）
     * @return 下一个可写下标
     */
    private static int appendMergedRuns(long[] runs, int count, boolean alongX, int[] out, int index) {
        int i = 0;
        while (i < count) {
            int line = runLine(runs[i]);
            int start = runStart(runs[i]);
            int end = start + SEGMENT_LENGTH;
            ++i;
            while (i < count && runLine(runs[i]) == line) {
                int nextStart = runStart(runs[i]);
                if (nextStart > end) {
                    // 同一条直线上但中间断开（两段互不相接的边界）：另起一段
                    break;
                }
                end = Math.max(end, nextStart + SEGMENT_LENGTH);
                ++i;
            }
            if (alongX) {
                out[index] = start;
                out[index + 1] = line;
                out[index + 2] = end;
                out[index + 3] = line;
            } else {
                out[index] = line;
                out[index + 1] = start;
                out[index + 2] = line;
                out[index + 3] = end;
            }
            index += STRIDE;
        }
        return index;
    }

    /** 与 XaeroHelper#packEdge 同式：把「区块坐标 + 一个方向」打包成一个 long */
    private static long packEdge(int chunkX, int chunkZ, int dx, int dz) {
        return MathUtils.packInt(2 * chunkX + dx, 2 * chunkZ + dz);
    }

    /**
     * 与 XaeroHelper#unpackEdge 同式：把打包的边还原成一条方块坐标下的轴对齐线段，写进 out。
     *
     * @return 下一个可写的下标（index + STRIDE）
     */
    private static int unpackEdge(long packed, int[] out, int index) {
        int packedX = MathUtils.unpackFirst(packed);
        int packedZ = MathUtils.unpackSecond(packed);
        int chunkX = packedX >> 1;
        int chunkZ = packedZ >> 1;
        int nextChunkX = packedX - chunkX;
        int nextChunkZ = packedZ - chunkZ;
        if (chunkX == nextChunkX) {
            // 打包点的 X 落在区块内部 -> 这条边是南北向的（z 恒定，x 走满 16 格）
            int lowZ = Math.min(nextChunkZ, chunkZ);
            out[index] = chunkX << 4;
            out[index + 1] = (lowZ + 1) << 4;
            out[index + 2] = (chunkX + 1) << 4;
            out[index + 3] = (lowZ + 1) << 4;
        } else {
            // 否则是东西向的（x 恒定，z 走满 16 格）
            int lowX = Math.min(nextChunkX, chunkX);
            out[index] = (lowX + 1) << 4;
            out[index + 1] = chunkZ << 4;
            out[index + 2] = (lowX + 1) << 4;
            out[index + 3] = (chunkZ + 1) << 4;
        }
        return index + STRIDE;
    }
}
