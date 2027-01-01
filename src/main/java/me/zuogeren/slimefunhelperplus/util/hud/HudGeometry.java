package me.zuogeren.slimefunhelperplus.util.hud;

/**
 * {@link HudCanvas} 内部几何工具：统一收拢非有限值检查、平方距离去重、
 * 外法线与斜接限幅计算、标准轮廓路径采样以及画布实例级复用缓冲。
 */
final class HudGeometry {
    static final float EPS = 1.0E-4F;
    static final float EPS_SQ = EPS * EPS;
    static final float MAX_MITER = 2.2F;
    static final float SHADOW_MAX_MITER = 1.45F;

    private HudGeometry() {
    }

    static boolean allFinite(float a, float b, float c) {
        return Float.isFinite(a) && Float.isFinite(b) && Float.isFinite(c);
    }

    static boolean allFinite(float a, float b, float c, float d) {
        return Float.isFinite(a) && Float.isFinite(b) && Float.isFinite(c) && Float.isFinite(d);
    }

    static float clampRadius(float r, float max) {
        return Float.isFinite(r) ? Math.max(0.0F, Math.min(max, r)) : 0.0F;
    }

    static int cornerSegments(float radius) {
        if (radius <= EPS) {
            return 0;
        }
        return Math.max(4, Math.min(16, (int) Math.ceil(radius * 1.1F)));
    }

    static int circleSegments(float radius) {
        return Math.max(16, Math.min(96, (int) Math.ceil(radius * Math.PI * 0.9D)));
    }

    static boolean isClose(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        return dx * dx + dy * dy < EPS_SQ;
    }

    /** 过滤非有限坐标与相邻重合点（闭合路径额外去除首尾重合点），返回有效顶点数。 */
    static int compactPoints(
            float[] rawXs, float[] rawYs, int rawCount, boolean closed, float[] outXs, float[] outYs) {
        int n = 0;
        for (int i = 0; i < rawCount; i++) {
            float x = rawXs[i];
            float y = rawYs[i];
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                continue;
            }
            if (n > 0 && isClose(outXs[n - 1], outYs[n - 1], x, y)) {
                continue;
            }
            outXs[n] = x;
            outYs[n] = y;
            n++;
        }
        if (closed && n >= 2 && isClose(outXs[0], outYs[0], outXs[n - 1], outYs[n - 1])) {
            n--;
        }
        return n;
    }

    /** 与 {@link #compactPoints} 相同，但同步保留每点颜色（{@code rawCols == null} 时跳过颜色写入）。 */
    static int compactColoredPoints(
            float[] rawXs,
            float[] rawYs,
            int[] rawCols,
            int uniformColor,
            int rawCount,
            boolean closed,
            float[] outXs,
            float[] outYs,
            int[] outCols) {
        int n = 0;
        for (int i = 0; i < rawCount; i++) {
            float x = rawXs[i];
            float y = rawYs[i];
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                continue;
            }
            if (n > 0 && isClose(outXs[n - 1], outYs[n - 1], x, y)) {
                continue;
            }
            outXs[n] = x;
            outYs[n] = y;
            outCols[n] = rawCols != null ? rawCols[i] : uniformColor;
            n++;
        }
        if (closed && n >= 2 && isClose(outXs[0], outYs[0], outXs[n - 1], outYs[n - 1])) {
            n--;
        }
        return n;
    }

    /** 屏幕坐标系（+Y 向下）的两倍有向面积：正值表示顺时针。 */
    static float signedArea2(float[] xs, float[] ys, int n) {
        float area2 = 0.0F;
        for (int i = 0; i < n; i++) {
            int next = i + 1;
            if (next == n) {
                next = 0;
            }
            area2 += xs[i] * ys[next] - xs[next] * ys[i];
        }
        return area2;
    }

    /**
     * 计算每条边的单位法线并返回最短有效边长（无有效边时为 {@code Float.POSITIVE_INFINITY}）。
     *
     * <p>{@code normalSign = +1} 时法线为 {@code (+dy, -dx)/len}（顺时针多边形外法线）；
     * {@code normalSign = -1} 时为 {@code (-dy, +dx)/len}（折线描边左法线）。
     */
    static float computeEdgeNormals(
            float[] px, float[] py, int segCount, int n, float normalSign, float[] enx, float[] eny) {
        float minEdge = Float.POSITIVE_INFINITY;
        for (int i = 0; i < segCount; i++) {
            int next = i + 1;
            if (next == n) {
                next = 0;
            }
            float dx = px[next] - px[i];
            float dy = py[next] - py[i];
            float len = (float) Math.hypot(dx, dy);
            if (len < EPS) {
                enx[i] = 0.0F;
                eny[i] = 0.0F;
            } else {
                enx[i] = (dy / len) * normalSign;
                eny[i] = (-dx / len) * normalSign;
                if (len < minEdge) {
                    minEdge = len;
                }
            }
        }
        return minEdge;
    }

    /** 计算相邻两条边法线的限幅斜接向量，避免锐角处顶点飞刺。 */
    static void computeMiter(
            float nx0,
            float ny0,
            float nx1,
            float ny1,
            float maxMiter,
            boolean fallbackBisector,
            float[] outX,
            float[] outY,
            int index) {
        float mx = nx0 + nx1;
        float my = ny0 + ny1;
        float denom = mx * nx1 + my * ny1;
        float vx;
        float vy;
        if (denom > 0.25F) {
            vx = mx / denom;
            vy = my / denom;
            float mLen = (float) Math.hypot(vx, vy);
            if (mLen > maxMiter) {
                float s = maxMiter / mLen;
                vx *= s;
                vy *= s;
            }
        } else if (fallbackBisector) {
            float mLen = (float) Math.hypot(mx, my);
            if (mLen > EPS) {
                vx = mx / mLen;
                vy = my / mLen;
            } else {
                vx = nx1;
                vy = ny1;
            }
        } else {
            vx = nx1;
            vy = ny1;
        }
        outX[index] = vx;
        outY[index] = vy;
    }

    static void buildRoundedRectPath(
            PathScratch path, float x, float y, float w, float h, float rTL, float rTR, float rBR, float rBL) {
        int segTL = cornerSegments(rTL);
        int segTR = cornerSegments(rTR);
        int segBR = cornerSegments(rBR);
        int segBL = cornerSegments(rBL);
        int cap = (segTL + 1) + (segTR + 1) + (segBR + 1) + (segBL + 1);
        path.reset(cap);

        // 顺时针依次采样：左上 -> 右上 -> 右下 -> 左下
        addArcPoints(path, x + rTL, y + rTL, rTL, 180.0D, 270.0D, segTL);
        addArcPoints(path, x + w - rTR, y + rTR, rTR, 270.0D, 360.0D, segTR);
        addArcPoints(path, x + w - rBR, y + h - rBR, rBR, 0.0D, 90.0D, segBR);
        addArcPoints(path, x + rBL, y + h - rBL, rBL, 90.0D, 180.0D, segBL);
    }

    static void buildChamferRectPath(
            PathScratch path,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL) {
        float maxCut = Math.min(w, h) * 0.5F;
        cutTL = clampRadius(cutTL, maxCut);
        cutTR = clampRadius(cutTR, maxCut);
        cutBR = clampRadius(cutBR, maxCut);
        cutBL = clampRadius(cutBL, maxCut);
        path.reset(8);
        if (cutTL > EPS) {
            path.add(x, y + cutTL);
            path.add(x + cutTL, y);
        } else {
            path.add(x, y);
        }
        if (cutTR > EPS) {
            path.add(x + w - cutTR, y);
            path.add(x + w, y + cutTR);
        } else {
            path.add(x + w, y);
        }
        if (cutBR > EPS) {
            path.add(x + w, y + h - cutBR);
            path.add(x + w - cutBR, y + h);
        } else {
            path.add(x + w, y + h);
        }
        if (cutBL > EPS) {
            path.add(x + cutBL, y + h);
            path.add(x, y + h - cutBL);
        } else {
            path.add(x, y + h);
        }
    }

    static void buildCirclePath(PathScratch path, float cx, float cy, float radius, int segs) {
        path.reset(segs);
        double step = (Math.PI * 2.0D) / segs;
        for (int i = 0; i < segs; i++) {
            double ang = i * step;
            path.add(cx + (float) Math.cos(ang) * radius, cy + (float) Math.sin(ang) * radius);
        }
    }

    static void buildArcPath(
            PathScratch path, float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, int segs) {
        path.reset(segs + 1);
        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            path.add(cx + (float) Math.cos(ang) * radius, cy + (float) Math.sin(ang) * radius);
        }
    }

    static void addArcPoints(
            PathScratch path, float cx, float cy, float r, double startDeg, double endDeg, int segs) {
        if (r <= EPS || segs <= 0) {
            path.add(cx, cy);
            return;
        }
        double startRad = Math.toRadians(startDeg);
        double endRad = Math.toRadians(endDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = startRad + (endRad - startRad) * i / segs;
            path.add(cx + (float) Math.cos(ang) * r, cy + (float) Math.sin(ang) * r);
        }
    }

    static int fillCornerArcPair(
            float[] ix,
            float[] iy,
            float[] ox,
            float[] oy,
            int offset,
            float cx,
            float cy,
            float innerR,
            float outerR,
            double startDeg,
            double endDeg,
            int segs) {
        double startRad = Math.toRadians(startDeg);
        double endRad = Math.toRadians(endDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = segs == 0 ? startRad : startRad + (endRad - startRad) * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            ix[offset] = cx + cos * innerR;
            iy[offset] = cy + sin * innerR;
            ox[offset] = cx + cos * outerR;
            oy[offset] = cy + sin * outerR;
            offset++;
        }
        return offset;
    }

    /** 单个 {@link HudCanvas} 实例持有的可复用几何缓冲，避免每帧频繁分配临时浮点数组。 */
    static final class Scratch {
        final PathScratch path = new PathScratch(72);
        float[] px = new float[72];
        float[] py = new float[72];
        int[] pc = new int[72];
        float[] enx = new float[72];
        float[] eny = new float[72];
        float[] mnx = new float[72];
        float[] mny = new float[72];
        float[] ix = new float[72];
        float[] iy = new float[72];
        float[] ox = new float[72];
        float[] oy = new float[72];
        int[] cols = new int[72];

        void ensureClean(int n) {
            if (px.length < n) {
                int cap = grow(px.length, n);
                px = new float[cap];
                py = new float[cap];
                pc = new int[cap];
            }
        }

        void ensureNormals(int n) {
            if (enx.length < n) {
                int cap = grow(enx.length, n);
                enx = new float[cap];
                eny = new float[cap];
            }
        }

        void ensureMiters(int n) {
            if (mnx.length < n) {
                int cap = grow(mnx.length, n);
                mnx = new float[cap];
                mny = new float[cap];
            }
        }

        void ensureRing(int n) {
            if (ix.length < n) {
                int cap = grow(ix.length, n);
                ix = new float[cap];
                iy = new float[cap];
                ox = new float[cap];
                oy = new float[cap];
                cols = new int[cap];
            }
        }

        void ensureOuter(int n) {
            if (ox.length < n) {
                int cap = grow(ox.length, n);
                ox = new float[cap];
                oy = new float[cap];
            }
        }

        private static int grow(int current, int needed) {
            return Math.max(needed, current << 1);
        }
    }

    static final class PathScratch {
        float[] xs;
        float[] ys;
        int count;

        PathScratch(int capacity) {
            this.xs = new float[capacity];
            this.ys = new float[capacity];
        }

        void reset(int minCapacity) {
            if (xs.length < minCapacity) {
                int cap = Math.max(minCapacity, xs.length << 1);
                xs = new float[cap];
                ys = new float[cap];
            }
            count = 0;
        }

        void add(float x, float y) {
            if (count > 0 && isClose(xs[count - 1], ys[count - 1], x, y)) {
                return;
            }
            if (count == xs.length) {
                int cap = xs.length << 1;
                float[] nxs = new float[cap];
                float[] nys = new float[cap];
                System.arraycopy(xs, 0, nxs, 0, count);
                System.arraycopy(ys, 0, nys, 0, count);
                xs = nxs;
                ys = nys;
            }
            xs[count] = x;
            ys[count] = y;
            count++;
        }
    }
}
