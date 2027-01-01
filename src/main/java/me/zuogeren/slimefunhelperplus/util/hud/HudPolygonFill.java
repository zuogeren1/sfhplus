package me.zuogeren.slimefunhelperplus.util.hud;

/**
 * {@link HudCanvas} 内部填充引擎：负责面积图、圆角/切角矩形、柔和阴影、
 * 圆形/扇形/扇环以及带 1 物理像素外缘抗锯齿的凸多边形纯色与纵向渐变填充。
 */
final class HudPolygonFill {
    private HudPolygonFill() {
    }

    static void fillAreaChart(
            HudCanvas canvas, float[] xs, float[] ys, int count, float baselineY, int topColor, int bottomColor) {
        if (xs == null
                || ys == null
                || count < 2
                || count > xs.length
                || count > ys.length
                || !Float.isFinite(baselineY)
                || (HudCanvas.isInvisible(topColor) && HudCanvas.isInvisible(bottomColor))) {
            return;
        }
        for (int i = 0; i < count - 1; i++) {
            if (!HudGeometry.allFinite(xs[i], ys[i], xs[i + 1], ys[i + 1])) {
                continue;
            }
            canvas.emitQuad(
                    xs[i], ys[i], topColor,
                    xs[i], baselineY, bottomColor,
                    xs[i + 1], baselineY, bottomColor,
                    xs[i + 1], ys[i + 1], topColor);
        }
    }

    static void fillAreaChart(
            HudCanvas canvas,
            float[] xs,
            float[] ys,
            int[] topColors,
            int[] bottomColors,
            int count,
            float baselineY) {
        if (xs == null
                || ys == null
                || topColors == null
                || bottomColors == null
                || count < 2
                || count > xs.length
                || count > ys.length
                || count > topColors.length
                || count > bottomColors.length
                || !Float.isFinite(baselineY)) {
            return;
        }
        for (int i = 0; i < count - 1; i++) {
            if (!HudGeometry.allFinite(xs[i], ys[i], xs[i + 1], ys[i + 1])) {
                continue;
            }
            canvas.emitQuad(
                    xs[i], ys[i], topColors[i],
                    xs[i], baselineY, bottomColors[i],
                    xs[i + 1], baselineY, bottomColors[i + 1],
                    xs[i + 1], ys[i + 1], topColors[i + 1]);
        }
    }

    static void fillRoundedRect(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float rTL,
            float rTR,
            float rBR,
            float rBL,
            int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(rTL, rTR, rBR, rBL)
                || w <= 0.0F
                || h <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        float maxR = Math.min(w, h) * 0.5F;
        rTL = HudGeometry.clampRadius(rTL, maxR);
        rTR = HudGeometry.clampRadius(rTR, maxR);
        rBR = HudGeometry.clampRadius(rBR, maxR);
        rBL = HudGeometry.clampRadius(rBL, maxR);
        if (rTL <= HudGeometry.EPS
                && rTR <= HudGeometry.EPS
                && rBR <= HudGeometry.EPS
                && rBL <= HudGeometry.EPS) {
            canvas.fillRect(x, y, w, h, color);
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildRoundedRectPath(path, x, y, w, h, rTL, rTR, rBR, rBL);
        fillConvexPolygon(canvas, path.xs, path.ys, path.count, color);
    }

    static void fillRoundedGradientV(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float rTL,
            float rTR,
            float rBR,
            float rBL,
            int topColor,
            int bottomColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(rTL, rTR, rBR, rBL)
                || w <= 0.0F
                || h <= 0.0F
                || (HudCanvas.isInvisible(topColor) && HudCanvas.isInvisible(bottomColor))) {
            return;
        }
        if (topColor == bottomColor) {
            fillRoundedRect(canvas, x, y, w, h, rTL, rTR, rBR, rBL, topColor);
            return;
        }
        float maxR = Math.min(w, h) * 0.5F;
        rTL = HudGeometry.clampRadius(rTL, maxR);
        rTR = HudGeometry.clampRadius(rTR, maxR);
        rBR = HudGeometry.clampRadius(rBR, maxR);
        rBL = HudGeometry.clampRadius(rBL, maxR);
        if (rTL <= HudGeometry.EPS
                && rTR <= HudGeometry.EPS
                && rBR <= HudGeometry.EPS
                && rBL <= HudGeometry.EPS) {
            canvas.fillGradientV(x, y, w, h, topColor, bottomColor);
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildRoundedRectPath(path, x, y, w, h, rTL, rTR, rBR, rBL);
        fillConvexPolygonGradientV(canvas, path.xs, path.ys, path.count, y, y + h, topColor, bottomColor);
    }

    static void fillChamferRect(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(cutTL, cutTR, cutBR, cutBL)
                || w <= 0.0F
                || h <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildChamferRectPath(path, x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        fillConvexPolygon(canvas, path.xs, path.ys, path.count, color);
    }

    static void fillChamferGradientV(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            int topColor,
            int bottomColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(cutTL, cutTR, cutBR, cutBL)
                || w <= 0.0F
                || h <= 0.0F
                || (HudCanvas.isInvisible(topColor) && HudCanvas.isInvisible(bottomColor))) {
            return;
        }
        if (topColor == bottomColor) {
            fillChamferRect(canvas, x, y, w, h, cutTL, cutTR, cutBR, cutBL, topColor);
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildChamferRectPath(path, x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        fillConvexPolygonGradientV(canvas, path.xs, path.ys, path.count, y, y + h, topColor, bottomColor);
    }

    static void dropShadowChamfer(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            float spread,
            int shadowColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(cutTL, cutTR, cutBR, cutBL)
                || !Float.isFinite(spread)
                || w <= 0.0F
                || h <= 0.0F
                || spread <= 0.0F
                || HudCanvas.isInvisible(shadowColor)) {
            return;
        }
        HudGeometry.Scratch scratch = canvas.scratch;
        HudGeometry.PathScratch path = scratch.path;
        HudGeometry.buildChamferRectPath(path, x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        scratch.ensureClean(path.count);
        int n = HudGeometry.compactPoints(path.xs, path.ys, path.count, true, scratch.px, scratch.py);
        if (n < 3) {
            return;
        }
        float[] px = scratch.px;
        float[] py = scratch.py;
        float area2 = HudGeometry.signedArea2(px, py, n);
        if (Math.abs(area2) < HudGeometry.EPS) {
            return;
        }
        scratch.ensureNormals(n);
        scratch.ensureOuter(n);
        scratch.ensureMiters(n);
        float[] enx = scratch.enx;
        float[] eny = scratch.eny;
        float[] ox = scratch.ox;
        float[] oy = scratch.oy;
        float[] vxBuf = scratch.mnx;
        float[] vyBuf = scratch.mny;
        HudGeometry.computeEdgeNormals(px, py, n, n, area2 > 0.0F ? 1.0F : -1.0F, enx, eny);
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            HudGeometry.computeMiter(
                    enx[prev], eny[prev], enx[i], eny[i],
                    HudGeometry.SHADOW_MAX_MITER, false, vxBuf, vyBuf, i);
            ox[i] = px[i] + vxBuf[i] * spread;
            oy[i] = py[i] + vyBuf[i] * spread;
        }
        emitFeatherRing(canvas, px, py, ox, oy, n, shadowColor, HudCanvas.transparent(shadowColor));
    }

    static void dropShadow(
            HudCanvas canvas, float x, float y, float w, float h, float radius, float spread, int shadowColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !Float.isFinite(radius)
                || !Float.isFinite(spread)
                || w <= 0.0F
                || h <= 0.0F
                || spread <= 0.0F
                || HudCanvas.isInvisible(shadowColor)) {
            return;
        }
        float maxR = Math.min(w, h) * 0.5F;
        float r = HudGeometry.clampRadius(radius, maxR);
        int segs = HudGeometry.cornerSegments(r + spread);
        int count = (segs + 1) * 4;
        HudGeometry.Scratch scratch = canvas.scratch;
        scratch.ensureRing(count);
        float[] ix = scratch.ix;
        float[] iy = scratch.iy;
        float[] ox = scratch.ox;
        float[] oy = scratch.oy;
        int idx = 0;
        idx = HudGeometry.fillCornerArcPair(ix, iy, ox, oy, idx, x + r, y + r, r, r + spread, 180.0D, 270.0D, segs);
        idx = HudGeometry.fillCornerArcPair(ix, iy, ox, oy, idx, x + w - r, y + r, r, r + spread, 270.0D, 360.0D, segs);
        idx = HudGeometry.fillCornerArcPair(ix, iy, ox, oy, idx, x + w - r, y + h - r, r, r + spread, 0.0D, 90.0D, segs);
        idx = HudGeometry.fillCornerArcPair(ix, iy, ox, oy, idx, x + r, y + h - r, r, r + spread, 90.0D, 180.0D, segs);
        emitFeatherRing(canvas, ix, iy, ox, oy, idx, shadowColor, HudCanvas.transparent(shadowColor));
    }

    static void fillCircle(HudCanvas canvas, float cx, float cy, float radius, int color) {
        if (!HudGeometry.allFinite(cx, cy, radius) || radius <= 0.0F || HudCanvas.isInvisible(color)) {
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildCirclePath(path, cx, cy, radius, HudGeometry.circleSegments(radius));
        fillConvexPolygon(canvas, path.xs, path.ys, path.count, color);
    }

    static void fillSector(
            HudCanvas canvas, float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, int color) {
        if (!HudGeometry.allFinite(cx, cy, radius, startAngleDeg)
                || !Float.isFinite(sweepAngleDeg)
                || radius <= 0.0F
                || Math.abs(sweepAngleDeg) < HudGeometry.EPS
                || HudCanvas.isInvisible(color)) {
            return;
        }
        if (Math.abs(sweepAngleDeg) >= 359.9F) {
            fillCircle(canvas, cx, cy, radius, color);
            return;
        }
        int fullSegs = HudGeometry.circleSegments(radius);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        float aa = canvas.aaWidth();
        float innerR = Math.max(0.0F, radius - aa * 0.5F);
        float outerR = innerR + aa;
        int edge = HudCanvas.transparent(color);
        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);

        float prevIx = cx + (float) Math.cos(startRad) * innerR;
        float prevIy = cy + (float) Math.sin(startRad) * innerR;
        float prevOx = cx + (float) Math.cos(startRad) * outerR;
        float prevOy = cy + (float) Math.sin(startRad) * outerR;

        for (int i = 1; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            float curIx = cx + cos * innerR;
            float curIy = cy + sin * innerR;
            float curOx = cx + cos * outerR;
            float curOy = cy + sin * outerR;
            canvas.emitTriangle(cx, cy, color, prevIx, prevIy, color, curIx, curIy, color);
            if (aa > 0.0F) {
                canvas.emitQuad(prevIx, prevIy, color, prevOx, prevOy, edge, curOx, curOy, edge, curIx, curIy, color);
            }
            prevIx = curIx;
            prevIy = curIy;
            prevOx = curOx;
            prevOy = curOy;
        }
    }

    static void fillAnnularSector(
            HudCanvas canvas,
            float cx,
            float cy,
            float innerR,
            float outerR,
            float startAngleDeg,
            float sweepAngleDeg,
            int color) {
        if (!HudGeometry.allFinite(cx, cy, innerR, outerR)
                || !Float.isFinite(startAngleDeg)
                || !Float.isFinite(sweepAngleDeg)
                || outerR <= 0.0F
                || outerR <= innerR + HudGeometry.EPS
                || Math.abs(sweepAngleDeg) < HudGeometry.EPS
                || HudCanvas.isInvisible(color)) {
            return;
        }
        if (innerR <= HudGeometry.EPS) {
            fillSector(canvas, cx, cy, outerR, startAngleDeg, sweepAngleDeg, color);
            return;
        }
        int fullSegs = HudGeometry.circleSegments(outerR);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        float aa = canvas.aaWidth();
        float band = outerR - innerR;
        float halfAa = Math.min(aa * 0.5F, band * 0.25F);
        float inCore = innerR + halfAa;
        float outCore = outerR - halfAa;
        float inOuter = Math.max(0.0F, innerR - halfAa);
        float outOuter = outerR + halfAa;
        int edge = HudCanvas.transparent(color);

        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);
        boolean closedRing = Math.abs(sweepAngleDeg) >= 359.9F;

        float prevCos = (float) Math.cos(startRad);
        float prevSin = (float) Math.sin(startRad);
        for (int i = 1; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            // 核心实心扇环带
            canvas.emitQuad(
                    cx + prevCos * inCore, cy + prevSin * inCore, color,
                    cx + prevCos * outCore, cy + prevSin * outCore, color,
                    cx + cos * outCore, cy + sin * outCore, color,
                    cx + cos * inCore, cy + sin * inCore, color);
            if (aa > 0.0F) {
                // 外弧羽化带
                canvas.emitQuad(
                        cx + prevCos * outCore, cy + prevSin * outCore, color,
                        cx + prevCos * outOuter, cy + prevSin * outOuter, edge,
                        cx + cos * outOuter, cy + sin * outOuter, edge,
                        cx + cos * outCore, cy + sin * outCore, color);
                // 内弧羽化带
                canvas.emitQuad(
                        cx + prevCos * inOuter, cy + prevSin * inOuter, edge,
                        cx + prevCos * inCore, cy + prevSin * inCore, color,
                        cx + cos * inCore, cy + sin * inCore, color,
                        cx + cos * inOuter, cy + sin * inOuter, edge);
            }
            prevCos = cos;
            prevSin = sin;
        }
        // 非闭合扇环为首尾两条径向直边补 1 物理像素外侧抗锯齿羽化，消除斜边锯齿
        if (aa > 0.0F && !closedRing) {
            float sign = sweepAngleDeg > 0.0F ? 1.0F : -1.0F;
            emitRadialEdgeFeather(canvas, cx, cy, inCore, outCore, startRad, -sign, aa, color, edge);
            emitRadialEdgeFeather(canvas, cx, cy, inCore, outCore, startRad + sweepRad, sign, aa, color, edge);
        }
    }

    static void fillTriangle(
            HudCanvas canvas, float x0, float y0, float x1, float y1, float x2, float y2, int color) {
        if (!HudGeometry.allFinite(x0, y0, x1, y1)
                || !Float.isFinite(x2)
                || !Float.isFinite(y2)
                || HudCanvas.isInvisible(color)) {
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        path.reset(3);
        path.add(x0, y0);
        path.add(x1, y1);
        path.add(x2, y2);
        fillConvexPolygon(canvas, path.xs, path.ys, path.count, color);
    }

    static void fillConvexPolygon(HudCanvas canvas, float[] xs, float[] ys, int count, int color) {
        if (xs == null
                || ys == null
                || count < 3
                || count > xs.length
                || count > ys.length
                || HudCanvas.isInvisible(color)) {
            return;
        }
        HudGeometry.Scratch scratch = canvas.scratch;
        scratch.ensureClean(count);
        float[] px = scratch.px;
        float[] py = scratch.py;
        int n = HudGeometry.compactPoints(xs, ys, count, true, px, py);
        if (n < 3) {
            return;
        }
        float area2 = HudGeometry.signedArea2(px, py, n);
        if (Math.abs(area2) < HudGeometry.EPS) {
            return;
        }
        float aa = canvas.aaWidth();
        if (aa <= 0.0F) {
            emitPolygonFan(canvas, px, py, n, color);
            return;
        }

        scratch.ensureNormals(n);
        scratch.ensureMiters(n);
        scratch.ensureRing(n);
        float[] enx = scratch.enx;
        float[] eny = scratch.eny;
        float minEdge = HudGeometry.computeEdgeNormals(px, py, n, n, area2 > 0.0F ? 1.0F : -1.0F, enx, eny);
        // 限制极小多边形的内缩量，防止内核顶点翻转
        float inset = Math.min(aa * 0.5F, minEdge * 0.25F);
        float outset = aa - inset;

        float[] ix = scratch.ix;
        float[] iy = scratch.iy;
        float[] ox = scratch.ox;
        float[] oy = scratch.oy;
        float[] vxBuf = scratch.mnx;
        float[] vyBuf = scratch.mny;
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            HudGeometry.computeMiter(
                    enx[prev], eny[prev], enx[i], eny[i],
                    HudGeometry.MAX_MITER, true, vxBuf, vyBuf, i);
            ix[i] = px[i] - vxBuf[i] * inset;
            iy[i] = py[i] - vyBuf[i] * inset;
            ox[i] = px[i] + vxBuf[i] * outset;
            oy[i] = py[i] + vyBuf[i] * outset;
        }
        emitPolygonFan(canvas, ix, iy, n, color);
        emitFeatherRing(canvas, ix, iy, ox, oy, n, color, HudCanvas.transparent(color));
    }

    static void fillConvexPolygonGradientV(
            HudCanvas canvas,
            float[] xs,
            float[] ys,
            int count,
            float minY,
            float maxY,
            int topColor,
            int bottomColor) {
        if (count < 3 || !Float.isFinite(minY) || !Float.isFinite(maxY)) {
            return;
        }
        HudGeometry.Scratch scratch = canvas.scratch;
        scratch.ensureClean(count);
        float[] px = scratch.px;
        float[] py = scratch.py;
        int n = HudGeometry.compactPoints(xs, ys, count, true, px, py);
        if (n < 3) {
            return;
        }
        float span = Math.max(HudGeometry.EPS, maxY - minY);
        float area2 = HudGeometry.signedArea2(px, py, n);
        if (Math.abs(area2) < HudGeometry.EPS) {
            return;
        }
        float aa = canvas.aaWidth();
        scratch.ensureRing(n);
        int[] cols = scratch.cols;
        if (aa <= 0.0F) {
            for (int i = 0; i < n; i++) {
                cols[i] = HudCanvas.lerpColor(topColor, bottomColor, (py[i] - minY) / span);
            }
            emitPolygonFanColored(canvas, px, py, cols, n);
            return;
        }

        scratch.ensureNormals(n);
        scratch.ensureMiters(n);
        float[] enx = scratch.enx;
        float[] eny = scratch.eny;
        float minEdge = HudGeometry.computeEdgeNormals(px, py, n, n, area2 > 0.0F ? 1.0F : -1.0F, enx, eny);
        float inset = Math.min(aa * 0.5F, minEdge * 0.25F);
        float outset = aa - inset;

        float[] ix = scratch.ix;
        float[] iy = scratch.iy;
        float[] ox = scratch.ox;
        float[] oy = scratch.oy;
        float[] vxBuf = scratch.mnx;
        float[] vyBuf = scratch.mny;
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            HudGeometry.computeMiter(
                    enx[prev], eny[prev], enx[i], eny[i],
                    HudGeometry.MAX_MITER, true, vxBuf, vyBuf, i);
            ix[i] = px[i] - vxBuf[i] * inset;
            iy[i] = py[i] - vyBuf[i] * inset;
            ox[i] = px[i] + vxBuf[i] * outset;
            oy[i] = py[i] + vyBuf[i] * outset;
            cols[i] = HudCanvas.lerpColor(topColor, bottomColor, (iy[i] - minY) / span);
        }
        emitPolygonFanColored(canvas, ix, iy, cols, n);
        for (int i = 0; i < n; i++) {
            int next = i + 1;
            if (next == n) {
                next = 0;
            }
            int c0 = cols[i];
            int c1 = cols[next];
            canvas.emitQuad(
                    ix[i], iy[i], c0,
                    ox[i], oy[i], HudCanvas.transparent(c0),
                    ox[next], oy[next], HudCanvas.transparent(c1),
                    ix[next], iy[next], c1);
        }
    }

    private static void emitRadialEdgeFeather(
            HudCanvas canvas,
            float cx,
            float cy,
            float r0,
            float r1,
            double rad,
            float tangentSign,
            float aa,
            int color,
            int edge) {
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float tx = -sin * tangentSign * aa;
        float ty = cos * tangentSign * aa;
        float x0 = cx + cos * r0;
        float y0 = cy + sin * r0;
        float x1 = cx + cos * r1;
        float y1 = cy + sin * r1;
        canvas.emitQuad(x0, y0, color, x1, y1, color, x1 + tx, y1 + ty, edge, x0 + tx, y0 + ty, edge);
    }

    private static void emitFeatherRing(
            HudCanvas canvas,
            float[] ix,
            float[] iy,
            float[] ox,
            float[] oy,
            int n,
            int innerColor,
            int outerColor) {
        for (int i = 0; i < n; i++) {
            int next = i + 1;
            if (next == n) {
                next = 0;
            }
            canvas.emitQuad(
                    ix[i], iy[i], innerColor,
                    ox[i], oy[i], outerColor,
                    ox[next], oy[next], outerColor,
                    ix[next], iy[next], innerColor);
        }
    }

    private static void emitPolygonFan(HudCanvas canvas, float[] xs, float[] ys, int n, int color) {
        int i = 1;
        while (i + 2 < n) {
            canvas.emitQuad(
                    xs[0], ys[0], color,
                    xs[i], ys[i], color,
                    xs[i + 1], ys[i + 1], color,
                    xs[i + 2], ys[i + 2], color);
            i += 2;
        }
        if (i + 1 < n) {
            canvas.emitTriangle(xs[0], ys[0], color, xs[i], ys[i], color, xs[i + 1], ys[i + 1], color);
        }
    }

    private static void emitPolygonFanColored(
            HudCanvas canvas, float[] xs, float[] ys, int[] cols, int n) {
        int i = 1;
        while (i + 2 < n) {
            canvas.emitQuad(
                    xs[0], ys[0], cols[0],
                    xs[i], ys[i], cols[i],
                    xs[i + 1], ys[i + 1], cols[i + 1],
                    xs[i + 2], ys[i + 2], cols[i + 2]);
            i += 2;
        }
        if (i + 1 < n) {
            canvas.emitTriangle(xs[0], ys[0], cols[0], xs[i], ys[i], cols[i], xs[i + 1], ys[i + 1], cols[i + 1]);
        }
    }
}
