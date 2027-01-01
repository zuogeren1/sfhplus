package me.zuogeren.slimefunhelperplus.util.hud;

import org.jetbrains.annotations.Nullable;

/**
 * {@link HudCanvas} 内部描边引擎：负责线段、虚线、折线、闭环描边以及实心带/羽化带/发丝线提交。
 */
final class HudPathStroke {
    private HudPathStroke() {
    }

    static void line(
            HudCanvas canvas, float x1, float y1, float x2, float y2, float thickness, int color1, int color2) {
        if (!HudGeometry.allFinite(x1, y1, x2, y2)
                || !Float.isFinite(thickness)
                || thickness <= 0.0F
                || (HudCanvas.isInvisible(color1) && HudCanvas.isInvisible(color2))) {
            return;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < HudGeometry.EPS) {
            HudPolygonFill.fillCircle(canvas, x1, y1, thickness * 0.5F, color1);
            return;
        }
        float nx = -dy / len;
        float ny = dx / len;
        emitBand(canvas, x1, y1, x2, y2, nx, ny, nx, ny, thickness, color1, color2, canvas.aaWidth());
    }

    static void dashedLine(
            HudCanvas canvas,
            float x1,
            float y1,
            float x2,
            float y2,
            float thickness,
            float dashLen,
            float gapLen,
            int color) {
        if (!HudGeometry.allFinite(x1, y1, x2, y2)
                || !HudGeometry.allFinite(thickness, dashLen, gapLen)
                || thickness <= 0.0F
                || dashLen <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        float total = (float) Math.hypot(dx, dy);
        if (total < HudGeometry.EPS) {
            return;
        }
        float ux = dx / total;
        float uy = dy / total;
        float step = dashLen + Math.max(0.0F, gapLen);
        for (float d = 0.0F; d < total; d += step) {
            float end = Math.min(total, d + dashLen);
            line(canvas, x1 + ux * d, y1 + uy * d, x1 + ux * end, y1 + uy * end, thickness, color, color);
        }
    }

    static void dashedRect(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float thickness,
            float dashLen,
            float gapLen,
            int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(thickness, dashLen, gapLen)
                || w <= 0.0F
                || h <= 0.0F
                || thickness <= 0.0F
                || dashLen <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        float half = thickness * 0.5F;
        float x0 = x + half;
        float y0 = y + half;
        float x1 = x + w - half;
        float y1 = y + h - half;
        if (x1 <= x0 || y1 <= y0) {
            canvas.strokeRect(x, y, w, h, thickness, color);
            return;
        }
        dashedLine(canvas, x0, y0, x1, y0, thickness, dashLen, gapLen, color);
        dashedLine(canvas, x0, y1, x1, y1, thickness, dashLen, gapLen, color);
        dashedLine(canvas, x0, y0, x0, y1, thickness, dashLen, gapLen, color);
        dashedLine(canvas, x1, y0, x1, y1, thickness, dashLen, gapLen, color);
    }

    static void strokeRoundedRect(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float rTL,
            float rTR,
            float rBR,
            float rBL,
            float thickness,
            int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(rTL, rTR, rBR, rBL)
                || !Float.isFinite(thickness)
                || w <= 0.0F
                || h <= 0.0F
                || thickness <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        float inset = thickness * 0.5F;
        float iw = w - thickness;
        float ih = h - thickness;
        if (iw <= HudGeometry.EPS || ih <= HudGeometry.EPS) {
            HudPolygonFill.fillRoundedRect(canvas, x, y, w, h, rTL, rTR, rBR, rBL, color);
            return;
        }
        float maxR = Math.min(iw, ih) * 0.5F;
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildRoundedRectPath(
                path,
                x + inset,
                y + inset,
                iw,
                ih,
                HudGeometry.clampRadius(rTL - inset, maxR),
                HudGeometry.clampRadius(rTR - inset, maxR),
                HudGeometry.clampRadius(rBR - inset, maxR),
                HudGeometry.clampRadius(rBL - inset, maxR));
        strokePath(canvas, path.xs, path.ys, null, color, path.count, thickness, true);
    }

    static void strokeChamferRect(
            HudCanvas canvas,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            float thickness,
            int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !HudGeometry.allFinite(cutTL, cutTR, cutBR, cutBL)
                || !Float.isFinite(thickness)
                || w <= 0.0F
                || h <= 0.0F
                || thickness <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        float inset = thickness * 0.5F;
        float iw = w - thickness;
        float ih = h - thickness;
        if (iw <= HudGeometry.EPS || ih <= HudGeometry.EPS) {
            HudPolygonFill.fillChamferRect(canvas, x, y, w, h, cutTL, cutTR, cutBR, cutBL, color);
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildChamferRectPath(
                path,
                x + inset,
                y + inset,
                iw,
                ih,
                Math.max(0.0F, cutTL - inset * 0.6F),
                Math.max(0.0F, cutTR - inset * 0.6F),
                Math.max(0.0F, cutBR - inset * 0.6F),
                Math.max(0.0F, cutBL - inset * 0.6F));
        strokePath(canvas, path.xs, path.ys, null, color, path.count, thickness, true);
    }

    static void strokeCircle(
            HudCanvas canvas, float cx, float cy, float radius, float thickness, int color) {
        if (!HudGeometry.allFinite(cx, cy, radius, thickness)
                || radius <= 0.0F
                || thickness <= 0.0F
                || HudCanvas.isInvisible(color)) {
            return;
        }
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildCirclePath(path, cx, cy, radius, HudGeometry.circleSegments(radius));
        strokePath(canvas, path.xs, path.ys, null, color, path.count, thickness, true);
    }

    static void strokeArc(
            HudCanvas canvas,
            float cx,
            float cy,
            float radius,
            float startAngleDeg,
            float sweepAngleDeg,
            float thickness,
            int color) {
        if (!HudGeometry.allFinite(cx, cy, radius, startAngleDeg)
                || !Float.isFinite(sweepAngleDeg)
                || !Float.isFinite(thickness)
                || radius <= 0.0F
                || thickness <= 0.0F
                || Math.abs(sweepAngleDeg) < HudGeometry.EPS
                || HudCanvas.isInvisible(color)) {
            return;
        }
        if (Math.abs(sweepAngleDeg) >= 359.9F) {
            strokeCircle(canvas, cx, cy, radius, thickness, color);
            return;
        }
        int fullSegs = HudGeometry.circleSegments(radius);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        HudGeometry.PathScratch path = canvas.scratch.path;
        HudGeometry.buildArcPath(path, cx, cy, radius, startAngleDeg, sweepAngleDeg, segs);
        strokePath(canvas, path.xs, path.ys, null, color, path.count, thickness, false);
    }

    static void strokePath(
            HudCanvas canvas,
            float[] rawXs,
            float[] rawYs,
            @Nullable int[] rawCols,
            int uniformColor,
            int rawCount,
            float thickness,
            boolean closed) {
        HudGeometry.Scratch scratch = canvas.scratch;
        scratch.ensureClean(rawCount);
        float[] px = scratch.px;
        float[] py = scratch.py;
        int[] pc = scratch.pc;
        int n = HudGeometry.compactColoredPoints(rawXs, rawYs, rawCols, uniformColor, rawCount, closed, px, py, pc);
        if (n < 2 || (closed && n < 3)) {
            if (n == 2) {
                line(canvas, px[0], py[0], px[1], py[1], thickness, pc[0], pc[1]);
            }
            return;
        }

        int segCount = closed ? n : n - 1;
        scratch.ensureNormals(segCount);
        scratch.ensureMiters(n);
        float[] snx = scratch.enx;
        float[] sny = scratch.eny;
        // 描边使用左法线 (-dy, +dx)/len，因此 normalSign 取 -1
        HudGeometry.computeEdgeNormals(px, py, segCount, n, -1.0F, snx, sny);

        float[] mnx = scratch.mnx;
        float[] mny = scratch.mny;
        for (int i = 0; i < n; i++) {
            if (!closed && i == 0) {
                mnx[i] = snx[0];
                mny[i] = sny[0];
            } else if (!closed && i == n - 1) {
                mnx[i] = snx[segCount - 1];
                mny[i] = sny[segCount - 1];
            } else {
                int prevSeg = (i + segCount - 1) % segCount;
                int nextSeg = i % segCount;
                HudGeometry.computeMiter(
                        snx[prevSeg], sny[prevSeg], snx[nextSeg], sny[nextSeg],
                        HudGeometry.MAX_MITER, true, mnx, mny, i);
            }
        }

        float aa = canvas.aaWidth();
        for (int i = 0; i < segCount; i++) {
            int j = i + 1;
            if (j == n) {
                j = 0;
            }
            emitBand(canvas, px[i], py[i], px[j], py[j], mnx[i], mny[i], mnx[j], mny[j], thickness, pc[i], pc[j], aa);
        }
    }

    /** 按端点法线提交单段描边：无抗锯齿单带、正常宽度三带（核心+双侧羽化）或超细发丝线双带。 */
    private static void emitBand(
            HudCanvas canvas,
            float x0,
            float y0,
            float x1,
            float y1,
            float nx0,
            float ny0,
            float nx1,
            float ny1,
            float thickness,
            int c0,
            int c1,
            float aa) {
        if (aa <= 0.0F) {
            float hw = thickness * 0.5F;
            canvas.emitQuad(
                    x0 - nx0 * hw, y0 - ny0 * hw, c0,
                    x0 + nx0 * hw, y0 + ny0 * hw, c0,
                    x1 + nx1 * hw, y1 + ny1 * hw, c1,
                    x1 - nx1 * hw, y1 - ny1 * hw, c1);
            return;
        }

        if (thickness > aa) {
            float hw = (thickness - aa) * 0.5F;
            float ow = hw + aa;
            int t0 = HudCanvas.transparent(c0);
            int t1 = HudCanvas.transparent(c1);

            float ilx0 = x0 - nx0 * hw;
            float ily0 = y0 - ny0 * hw;
            float irx0 = x0 + nx0 * hw;
            float iry0 = y0 + ny0 * hw;
            float ilx1 = x1 - nx1 * hw;
            float ily1 = y1 - ny1 * hw;
            float irx1 = x1 + nx1 * hw;
            float iry1 = y1 + ny1 * hw;

            float olx0 = x0 - nx0 * ow;
            float oly0 = y0 - ny0 * ow;
            float orx0 = x0 + nx0 * ow;
            float ory0 = y0 + ny0 * ow;
            float olx1 = x1 - nx1 * ow;
            float oly1 = y1 - ny1 * ow;
            float orx1 = x1 + nx1 * ow;
            float ory1 = y1 + ny1 * ow;

            // 核心实线带 + 两侧各 1 物理像素羽化带（alpha 线性衰减至 0）
            canvas.emitQuad(ilx0, ily0, c0, irx0, iry0, c0, irx1, iry1, c1, ilx1, ily1, c1);
            canvas.emitQuad(olx0, oly0, t0, ilx0, ily0, c0, ilx1, ily1, c1, olx1, oly1, t1);
            canvas.emitQuad(irx0, iry0, c0, orx0, ory0, t0, orx1, ory1, t1, irx1, iry1, c1);
        } else {
            // 超细发丝线（小于 1 物理像素）：按比例降低中心不透明度并向两侧羽化
            float alphaScale = thickness / aa;
            int sc0 = HudCanvas.scaleAlpha(c0, alphaScale);
            int sc1 = HudCanvas.scaleAlpha(c1, alphaScale);
            int t0 = HudCanvas.transparent(c0);
            int t1 = HudCanvas.transparent(c1);
            canvas.emitQuad(
                    x0 - nx0 * aa, y0 - ny0 * aa, t0,
                    x0, y0, sc0,
                    x1, y1, sc1,
                    x1 - nx1 * aa, y1 - ny1 * aa, t1);
            canvas.emitQuad(
                    x0, y0, sc0,
                    x0 + nx0 * aa, y0 + ny0 * aa, t0,
                    x1 + nx1 * aa, y1 + ny1 * aa, t1,
                    x1, y1, sc1);
        }
    }
}
