package com.pigautoclicker.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Pure Java, zero-dependency detector for top-down 3D piggy banks.
 *
 * Strategy (rotation-invariant, scale-invariant, overlap-tolerant):
 *  1. Downscale the input frame to a compact working resolution (~480 px short side).
 *  2. Classify pixels into three binary masks:
 *       - pinkMask: salmon/pink piggy body
 *       - darkMask: dark maroon/black coin slot
 *       - eyeMask:  bright cream/white eye spheres
 *  3. Find 8-connected components of darkMask that match an elongated, solid bar
 *     (the coin slot on the pig's back). Using the coin slot naturally separates
 *     pigs even when their snouts, ears, or bodies touch/overlap.
 *  4. Run 2D PCA on each slot component to get exact orientation, length, width,
 *     elongation, and rectangular fill ratio.
 *  5. Verify scale-invariant pink surround rings + perpendicular flanks around the slot.
 *  6. Verify eye-white presence asymmetrically at one end (+u or -u) along the slot axis
 *     so pink UI buttons with dark text are rejected and pig orientation is recovered.
 *  7. Apply Non-Maximum Suppression (NMS) and map coordinates back to full resolution.
 */
public final class PigDetector {

    public enum Sensitivity {
        STRICT,
        BALANCED,
        SENSITIVE
    }

    public static final class Config {
        public Sensitivity sensitivity = Sensitivity.BALANCED;
        public boolean requireEyes = true;
        /** Optional region in full-resolution screen coordinates to ignore (e.g. floating pill). */
        public boolean hasExcludeRect = false;
        public int excludeLeft, excludeTop, excludeRight, excludeBottom;
        /** Working grid target for the shorter image dimension. */
        public int targetShortSide = 480;
    }

    public static final class PigMatch {
        /** Center in original image coordinates (ideal tap point). */
        public final float x;
        public final float y;
        /** Estimated full-resolution coin slot length. */
        public final float slotLength;
        /** Estimated full-resolution coin slot width. */
        public final float slotWidth;
        /** Estimated full-resolution body radius (for overlay drawing). */
        public final float bodyRadius;
        /** Principal slot angle in radians, directed from tail -> head. */
        public final float headAngleRad;
        /** Fraction of pink pixels around the coin slot (0..1). */
        public final float pinkScore;
        /** Relative eye-white score on the detected head side (0..1+). */
        public final float eyeScore;
        /** Overall confidence score (0..1). */
        public final float confidence;

        public PigMatch(float x, float y, float slotLength, float slotWidth,
                        float bodyRadius, float headAngleRad,
                        float pinkScore, float eyeScore, float confidence) {
            this.x = x;
            this.y = y;
            this.slotLength = slotLength;
            this.slotWidth = slotWidth;
            this.bodyRadius = bodyRadius;
            this.headAngleRad = headAngleRad;
            this.pinkScore = pinkScore;
            this.eyeScore = eyeScore;
            this.confidence = confidence;
        }
    }

    public static final class DetectionResult {
        public final List<PigMatch> matches;
        public final long elapsedMs;
        public final int workWidth;
        public final int workHeight;
        public final float scaleToOriginal;

        public DetectionResult(List<PigMatch> matches, long elapsedMs,
                               int workWidth, int workHeight, float scaleToOriginal) {
            this.matches = matches;
            this.elapsedMs = elapsedMs;
            this.workWidth = workWidth;
            this.workHeight = workHeight;
            this.scaleToOriginal = scaleToOriginal;
        }
    }

    private static final int[] DX8 = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DY8 = {0, 0, 1, -1, 1, -1, 1, -1};

    private static final int RING_ANGLES = 16;
    private static final float[] COS_RING = new float[RING_ANGLES];
    private static final float[] SIN_RING = new float[RING_ANGLES];

    static {
        for (int i = 0; i < RING_ANGLES; i++) {
            double a = (2.0 * Math.PI * i) / RING_ANGLES;
            COS_RING[i] = (float) Math.cos(a);
            SIN_RING[i] = (float) Math.sin(a);
        }
    }

    // Reusable scratch buffers to keep GC churn near zero on repeated scans.
    private byte[] pinkMask = new byte[0];
    private byte[] darkMask = new byte[0];
    private byte[] visited = new byte[0];
    private int[] queue = new int[0];
    private int[] compBuf = new int[0];
    private int[] workRgb = new int[0];

    private void ensureCapacity(int size) {
        if (pinkMask.length < size) {
            pinkMask = new byte[size];
            darkMask = new byte[size];
            visited = new byte[size];
            queue = new int[size];
            compBuf = new int[size];
            workRgb = new int[size];
        } else {
            java.util.Arrays.fill(visited, 0, size, (byte) 0);
        }
    }

    /**
     * Detect pigs in an ARGB pixel array (0xAARRGGBB).
     */
    public DetectionResult detect(int[] argb, int width, int height, Config config) {
        long startNs = System.nanoTime();
        if (argb == null || width <= 0 || height <= 0 || argb.length < width * height) {
            return new DetectionResult(Collections.<PigMatch>emptyList(), 0, 0, 0, 1f);
        }
        if (config == null) {
            config = new Config();
        }

        int shortSide = Math.min(width, height);
        float scaleToWork = 1.0f;
        if (shortSide > config.targetShortSide && config.targetShortSide > 64) {
            scaleToWork = (float) config.targetShortSide / (float) shortSide;
        }
        int sw = Math.max(1, Math.round(width * scaleToWork));
        int sh = Math.max(1, Math.round(height * scaleToWork));
        float scaleX = (float) width / (float) sw;
        float scaleY = (float) height / (float) sh;
        float avgScale = 0.5f * (scaleX + scaleY);
        int total = sw * sh;

        ensureCapacity(total);

        // Thresholds tuned by sensitivity preset.
        final int pinkMinR, pinkMinG, pinkMinB, pinkMinRG, pinkMinRB, pinkMaxGBDiff;
        final int darkMaxR, darkMaxG, darkMaxB;
        final int eyeDeltaG, eyeDeltaB, minPupilHits;
        final float minElong, minFill, minPinkRing, minSidePink, minEyeRatio, maxEyeOtherRatio;

        switch (config.sensitivity) {
            case STRICT:
                pinkMinR = 165; pinkMinG = 95; pinkMinB = 80;
                pinkMinRG = 42; pinkMinRB = 52; pinkMaxGBDiff = 38;
                darkMaxR = 105; darkMaxG = 52; darkMaxB = 58;
                eyeDeltaG = 28; eyeDeltaB = 22; minPupilHits = 3;
                minElong = 2.8f; minFill = 0.52f;
                minPinkRing = 0.72f; minSidePink = 0.75f;
                minEyeRatio = 0.025f; maxEyeOtherRatio = 0.35f;
                break;
            case SENSITIVE:
                pinkMinR = 115; pinkMinG = 60; pinkMinB = 48;
                pinkMinRG = 22; pinkMinRB = 28; pinkMaxGBDiff = 62;
                darkMaxR = 132; darkMaxG = 74; darkMaxB = 80;
                eyeDeltaG = 14; eyeDeltaB = 12; minPupilHits = 1;
                minElong = 2.0f; minFill = 0.40f;
                minPinkRing = 0.52f; minSidePink = 0.60f;
                minEyeRatio = 0.012f; maxEyeOtherRatio = 0.55f;
                break;
            case BALANCED:
            default:
                pinkMinR = 135; pinkMinG = 74; pinkMinB = 58;
                pinkMinRG = 30; pinkMinRB = 38; pinkMaxGBDiff = 52;
                darkMaxR = 120; darkMaxG = 64; darkMaxB = 68;
                eyeDeltaG = 20; eyeDeltaB = 16; minPupilHits = 2;
                minElong = 2.3f; minFill = 0.46f;
                minPinkRing = 0.62f; minSidePink = 0.68f;
                minEyeRatio = 0.018f; maxEyeOtherRatio = 0.45f;
                break;
        }

        // Pass 1: Downsample and classify pixels.
        for (int wy = 0; wy < sh; wy++) {
            int sy = Math.min(height - 1, (int) ((wy + 0.5f) * scaleY));
            int srcRow = sy * width;
            int dstRow = wy * sw;
            for (int wx = 0; wx < sw; wx++) {
                int sx = Math.min(width - 1, (int) ((wx + 0.5f) * scaleX));
                int c = argb[srcRow + sx];
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                int idx = dstRow + wx;
                workRgb[idx] = c;

                // Pink body: warm salmon-pink, bright, G and B relatively close.
                int gbDiff = g >= b ? (g - b) : (b - g);
                pinkMask[idx] = (r >= pinkMinR && g >= pinkMinG && b >= pinkMinB
                        && r > g + pinkMinRG && r > b + pinkMinRB
                        && gbDiff <= pinkMaxGBDiff) ? (byte) 1 : (byte) 0;

                // Coin slot: dark maroon/brown/black, red usually >= green.
                darkMask[idx] = (r <= darkMaxR && g <= darkMaxG && b <= darkMaxB
                        && r + 15 >= g) ? (byte) 1 : (byte) 0;
            }
        }

        int workShort = Math.min(sw, sh);
        // Scale-invariant coin-slot bounds relative to working short side.
        // At 480px short side, a typical pig slot is ~24px long (~85px^2).
        // Allow pigs roughly from 0.35x to 3.0x that size!
        int minSlotArea = Math.max(8, (int) (workShort * workShort * 0.000045f));
        int maxSlotArea = Math.max(800, (int) (workShort * workShort * 0.009f));
        float minSlotLen = Math.max(7.0f, workShort * 0.016f);
        float maxSlotLen = workShort * 0.32f;

        List<PigMatch> candidates = new ArrayList<>();

        // Pass 2: Connected components on darkMask (8-connected).
        for (int wy = 1; wy < sh - 1; wy++) {
            int row = wy * sw;
            for (int wx = 1; wx < sw - 1; wx++) {
                int start = row + wx;
                if (darkMask[start] == 0 || visited[start] != 0) {
                    continue;
                }

                int qHead = 0;
                int qTail = 0;
                int compSize = 0;
                visited[start] = 1;
                queue[qTail++] = start;

                double sumX = 0, sumY = 0;
                boolean touchesBorder = false;

                while (qHead < qTail) {
                    int cur = queue[qHead++];
                    int cy = cur / sw;
                    int cx = cur - cy * sw;
                    if (cx == 0 || cy == 0 || cx == sw - 1 || cy == sh - 1) {
                        touchesBorder = true;
                    }
                    if (compSize < compBuf.length) {
                        compBuf[compSize++] = cur;
                    }
                    sumX += cx;
                    sumY += cy;

                    // Early skip if component grows far larger than any coin slot.
                    if (compSize > maxSlotArea) {
                        while (qHead < qTail) {
                            int c2 = queue[qHead++];
                            int y2 = c2 / sw;
                            int x2 = c2 - y2 * sw;
                            for (int d = 0; d < 8; d++) {
                                int nx = x2 + DX8[d];
                                int ny = y2 + DY8[d];
                                if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                                    int ni = ny * sw + nx;
                                    if (darkMask[ni] != 0 && visited[ni] == 0) {
                                        visited[ni] = 1;
                                        queue[qTail++] = ni;
                                    }
                                }
                            }
                        }
                        break;
                    }

                    for (int d = 0; d < 8; d++) {
                        int nx = cx + DX8[d];
                        int ny = cy + DY8[d];
                        if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                            int ni = ny * sw + nx;
                            if (darkMask[ni] != 0 && visited[ni] == 0) {
                                visited[ni] = 1;
                                queue[qTail++] = ni;
                            }
                        }
                    }
                }

                if (touchesBorder || compSize < minSlotArea || compSize > maxSlotArea) {
                    continue;
                }

                double cx = sumX / compSize;
                double cy = sumY / compSize;

                // Optional exclusion rect check (skip our own floating control pill).
                float origX = (float) (cx * scaleX);
                float origY = (float) (cy * scaleY);
                if (config.hasExcludeRect
                        && origX >= config.excludeLeft && origX <= config.excludeRight
                        && origY >= config.excludeTop && origY <= config.excludeBottom) {
                    continue;
                }

                // 2D covariance PCA for exact orientation & elongation.
                double mxx = 0, myy = 0, mxy = 0;
                for (int i = 0; i < compSize; i++) {
                    int idx = compBuf[i];
                    int py = idx / sw;
                    int px = idx - py * sw;
                    double dx = px - cx;
                    double dy = py - cy;
                    mxx += dx * dx;
                    myy += dy * dy;
                    mxy += dx * dy;
                }
                mxx /= compSize;
                myy /= compSize;
                mxy /= compSize;

                double halfTr = 0.5 * (mxx + myy);
                double det = mxx * myy - mxy * mxy;
                double disc = Math.sqrt(Math.max(0.0, halfTr * halfTr - det));
                double l1 = halfTr + disc;
                double l2 = Math.max(0.15, halfTr - disc);
                float elong = (float) Math.sqrt(l1 / l2);

                if (elong < minElong || elong > 16.0f) {
                    continue;
                }

                double angle = 0.5 * Math.atan2(2.0 * mxy, mxx - myy);
                float ux = (float) Math.cos(angle);
                float uy = (float) Math.sin(angle);
                float vx = -uy;
                float vy = ux;

                // Project pixels onto principal axes to measure rotated bbox length/width/fill.
                float minU = Float.MAX_VALUE, maxU = -Float.MAX_VALUE;
                float minV = Float.MAX_VALUE, maxV = -Float.MAX_VALUE;
                for (int i = 0; i < compSize; i++) {
                    int idx = compBuf[i];
                    int py = idx / sw;
                    int px = idx - py * sw;
                    float dx = (float) (px - cx);
                    float dy = (float) (py - cy);
                    float u = dx * ux + dy * uy;
                    float v = dx * vx + dy * vy;
                    if (u < minU) minU = u;
                    if (u > maxU) maxU = u;
                    if (v < minV) minV = v;
                    if (v > maxV) maxV = v;
                }

                float rotLen = (maxU - minU) + 1.0f;
                float rotWid = (maxV - minV) + 1.0f;
                if (rotLen < minSlotLen || rotLen > maxSlotLen) {
                    continue;
                }

                float fill = compSize / (rotLen * rotWid);
                if (fill < minFill) {
                    continue;
                }

                // Verify immediate perpendicular flanks of the slot are pink AND measure local body RGB.
                int sideOk = 0;
                int sideTot = 0;
                long sumBodyR = 0, sumBodyG = 0, sumBodyB = 0;
                float[] uFrac = {-0.30f, -0.10f, 0.10f, 0.30f};
                float[] vMult = {0.26f, 0.45f, 0.68f};
                for (float uf : uFrac) {
                    float du = uf * rotLen;
                    for (float vm : vMult) {
                        float dv = vm * rotLen;
                        for (int s = -1; s <= 1; s += 2) {
                            int rx = Math.round((float) cx + du * ux + (s * dv) * vx);
                            int ry = Math.round((float) cy + du * uy + (s * dv) * vy);
                            if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                                int idx = ry * sw + rx;
                                sideTot++;
                                if (pinkMask[idx] != 0) {
                                    sideOk++;
                                    int c = workRgb[idx];
                                    sumBodyR += (c >>> 16) & 0xFF;
                                    sumBodyG += (c >>> 8) & 0xFF;
                                    sumBodyB += c & 0xFF;
                                }
                            }
                        }
                    }
                }
                if (sideTot == 0 || sideOk == 0) {
                    continue;
                }
                float sidePink = (float) sideOk / (float) sideTot;
                if (sidePink < minSidePink) {
                    continue;
                }

                // Local pink body baseline color makes eye detection robust to Night Light / brightness!
                int bodyAvgR = (int) (sumBodyR / sideOk);
                int bodyAvgG = (int) (sumBodyG / sideOk);
                int bodyAvgB = (int) (sumBodyB / sideOk);

                // Verify multi-ring pink surround scaled by slot length (tolerant of edges & overlaps).
                int ringOk = 0;
                int ringTot = 0;
                float[] ringMults = {0.42f, 0.72f, 0.96f};
                for (float mult : ringMults) {
                    float rad = rotLen * mult;
                    for (int k = 0; k < RING_ANGLES; k++) {
                        int rx = Math.round((float) cx + rad * COS_RING[k]);
                        int ry = Math.round((float) cy + rad * SIN_RING[k]);
                        if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                            ringTot++;
                            if (pinkMask[ry * sw + rx] != 0) {
                                ringOk++;
                            }
                        }
                    }
                }
                float pinkRing = (ringTot > 0) ? ((float) ringOk / (float) ringTot) : 0f;
                if (pinkRing < minPinkRing) {
                    continue;
                }

                // Verify head-end eye whites asymmetrically (+u vs -u), relative to local pink body.
                int minEyeR = Math.max(150, bodyAvgR - 18);
                int minEyeG = Math.min(242, bodyAvgG + eyeDeltaG);
                int minEyeB = Math.min(238, bodyAvgB + eyeDeltaB);

                EyeStats posEye = measureEyeRegion(sw, sh, (float) cx, (float) cy, ux, uy, vx, vy,
                        rotLen, +1f, minEyeR, minEyeG, minEyeB);
                EyeStats negEye = measureEyeRegion(sw, sh, (float) cx, (float) cy, ux, uy, vx, vy,
                        rotLen, -1f, minEyeR, minEyeG, minEyeB);

                float bestEyeRatio = Math.max(posEye.whiteRatio, negEye.whiteRatio);
                float otherEyeRatio = Math.min(posEye.whiteRatio, negEye.whiteRatio);
                boolean headPositive = posEye.whiteRatio >= negEye.whiteRatio;
                int bestPupil = headPositive ? posEye.darkCount : negEye.darkCount;

                // Real pigs have bright eye whites + dark pupils/nostrils at the head end,
                // and ~0 white at the tail end (eliminates white-backed UI decoys too!).
                if (config.requireEyes) {
                    if (bestEyeRatio < minEyeRatio) {
                        continue;
                    }
                    if (otherEyeRatio > 0.012f && otherEyeRatio > bestEyeRatio * maxEyeOtherRatio) {
                        continue;
                    }
                    if (bestPupil < minPupilHits) {
                        continue;
                    }
                }

                // Verify rear end stays pink (tail end isn't a hard-cut UI banner).
                float tailSign = headPositive ? -1f : +1f;
                float rearPink = sampleTailPink(sw, sh, (float) cx, (float) cy, ux, uy, vx, vy, rotLen, tailSign);
                if (rearPink < 0.45f) {
                    continue;
                }

                float headAngle = (float) (headPositive ? angle : angle + Math.PI);
                // Normalize confidence into 0..1.
                float elongScore = clamp01(1.0f - Math.abs(elong - 5.5f) / 6.0f);
                float eyeConf = clamp01(bestEyeRatio / 0.075f);
                float asymScore = bestEyeRatio > 0.001f ? clamp01(1.0f - otherEyeRatio / bestEyeRatio) : 0.0f;
                float confidence = config.requireEyes
                        ? clamp01(0.32f * pinkRing + 0.20f * sidePink + 0.14f * elongScore + 0.22f * eyeConf + 0.12f * asymScore)
                        : clamp01(0.45f * pinkRing + 0.30f * sidePink + 0.25f * elongScore);

                float slotLenOrig = rotLen * avgScale;
                float slotWidOrig = rotWid * avgScale;
                float bodyRadiusOrig = slotLenOrig * 1.65f;

                candidates.add(new PigMatch(
                        origX, origY,
                        slotLenOrig, slotWidOrig, bodyRadiusOrig,
                        headAngle, pinkRing, bestEyeRatio, confidence
                ));
            }
        }

        // Pass 3: Sort by confidence descending and apply NMS.
        Collections.sort(candidates, new Comparator<PigMatch>() {
            @Override
            public int compare(PigMatch a, PigMatch b) {
                return Float.compare(b.confidence, a.confidence);
            }
        });

        List<PigMatch> kept = new ArrayList<>();
        for (PigMatch cand : candidates) {
            boolean suppressed = false;
            for (PigMatch k : kept) {
                float dx = cand.x - k.x;
                float dy = cand.y - k.y;
                float minDist = Math.min(cand.slotLength, k.slotLength) * 1.85f;
                if (dx * dx + dy * dy < minDist * minDist) {
                    suppressed = true;
                    break;
                }
            }
            if (!suppressed) {
                kept.add(cand);
            }
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new DetectionResult(kept, elapsedMs, sw, sh, avgScale);
    }

    private static final class EyeStats {
        final float whiteRatio;
        final int darkCount;

        EyeStats(float whiteRatio, int darkCount) {
            this.whiteRatio = whiteRatio;
            this.darkCount = darkCount;
        }
    }

    private EyeStats measureEyeRegion(int sw, int sh, float cx, float cy,
                                      float ux, float uy, float vx, float vy,
                                      float rotLen, float sign,
                                      int minEyeR, int minEyeG, int minEyeB) {
        int uStart = Math.max(1, Math.round(rotLen * 0.78f));
        int uEnd = Math.max(uStart + 1, Math.round(rotLen * 2.05f));
        int vRange = Math.max(2, Math.round(rotLen * 1.05f));
        // Adaptive stride keeps eye sampling O(1) even for giant pigs.
        int step = Math.max(1, Math.round(rotLen / 20.0f));

        int whiteHits = 0;
        int darkHits = 0;
        int samples = 0;
        for (int du = uStart; du <= uEnd; du += step) {
            float baseX = cx + sign * du * ux;
            float baseY = cy + sign * du * uy;
            for (int dv = -vRange; dv <= vRange; dv += step) {
                int rx = Math.round(baseX + dv * vx);
                int ry = Math.round(baseY + dv * vy);
                if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                    samples++;
                    int idx = ry * sw + rx;
                    if (darkMask[idx] != 0) {
                        darkHits++;
                    } else {
                        int c = workRgb[idx];
                        int r = (c >>> 16) & 0xFF;
                        int g = (c >>> 8) & 0xFF;
                        int b = c & 0xFF;
                        // Relative eye whiteness: brighter than surrounding pink body in G and B,
                        // and not super saturated (r-g isn't wildly pink).
                        if (r >= minEyeR && g >= minEyeG && b >= minEyeB && (r - g) <= 55) {
                            whiteHits++;
                        }
                    }
                }
            }
        }
        float ratio = samples > 0 ? ((float) whiteHits / (float) samples) : 0f;
        return new EyeStats(ratio, darkHits);
    }

    private float sampleTailPink(int sw, int sh, float cx, float cy,
                                 float ux, float uy, float vx, float vy,
                                 float rotLen, float tailSign) {
        int ok = 0;
        int tot = 0;
        float[] uMults = {0.72f, 1.05f, 1.35f};
        float[] vMults = {-0.45f, 0.0f, 0.45f};
        for (float um : uMults) {
            float du = tailSign * um * rotLen;
            for (float vm : vMults) {
                float dv = vm * rotLen;
                int rx = Math.round(cx + du * ux + dv * vx);
                int ry = Math.round(cy + du * uy + dv * vy);
                if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                    tot++;
                    if (pinkMask[ry * sw + rx] != 0) {
                        ok++;
                    }
                }
            }
        }
        return tot > 0 ? ((float) ok / (float) tot) : 0f;
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }
}
