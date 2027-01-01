package com.pigautoclicker.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Pure Java, zero-dependency detector for top-down 3D piggy banks and blue/orange fish.
 *
 * Pig strategy (rotation-invariant, scale-invariant, overlap-tolerant):
 *  - Detect dark maroon/black elongated coin slots via 8-connected components + 2D PCA.
 *  - Verify multi-ring pink body surround + perpendicular pink flanks.
 *  - Verify asymmetric head-end eye whites & pupils relative to local pink body color.
 *
 * Fish strategy (rotation-invariant, mirror-invariant, scale-invariant):
 *  - Detect vivid blue/cyan dorsal body via 8-connected components + 2D PCA.
 *  - Verify adjacent saturated orange tail/fins (with tail asymmetry giving exact head direction).
 *  - Verify adjacent cream belly flank and shift tap center onto the full fish body center.
 *  - Strictly reject pure bright green (#00E676), yellow (#FFE600), and lime (#C6FF00)
 *    so the app's own debug overlay never triggers self-detection.
 */
public final class PigDetector {

    public enum TargetType {
        PIG,
        FISH,
        PIG_SHAPE
    }

    public enum Sensitivity {
        STRICT,
        BALANCED,
        SENSITIVE
    }

    public static final class Config {
        public Sensitivity sensitivity = Sensitivity.BALANCED;
        public boolean detectPigs = true;
        public boolean detectFish = true;
        /** When ROI is active, also match color-agnostic pig-like shapes (slot+body or oval silhouette). */
        public boolean detectPigShapesInRoi = true;
        public boolean requireEyes = true;
        /** Optional region in full-resolution screen coordinates to ignore (e.g. floating pill). */
        public boolean hasExcludeRect = false;
        public int excludeLeft, excludeTop, excludeRight, excludeBottom;
        /** Optional region of interest in full-resolution coordinates; only detect inside this box. */
        public boolean hasRoiRect = false;
        public int roiLeft, roiTop, roiRight, roiBottom;
        /** Working grid target for the shorter image dimension. */
        public int targetShortSide = 480;
    }

    public static final class PigMatch {
        /** Detected object type (piggy bank or fish). */
        public final TargetType type;
        /** Center in original image coordinates (ideal tap point). */
        public final float x;
        public final float y;
        /** Estimated full-resolution primary feature length (coin slot for pig, blue back for fish). */
        public final float slotLength;
        /** Estimated full-resolution primary feature width. */
        public final float slotWidth;
        /** Estimated full-resolution body radius (for overlay drawing). */
        public final float bodyRadius;
        /** Orientation angle in radians, directed from tail -> head. */
        public final float headAngleRad;
        /** Primary body color score (pink surround for pig, orange-fin score for fish). */
        public final float pinkScore;
        /** Secondary feature score (eye-white ratio for pig, cream-belly ratio for fish). */
        public final float eyeScore;
        /** Overall confidence score (0..1). */
        public final float confidence;

        public PigMatch(float x, float y, float slotLength, float slotWidth,
                        float bodyRadius, float headAngleRad,
                        float pinkScore, float eyeScore, float confidence) {
            this(TargetType.PIG, x, y, slotLength, slotWidth, bodyRadius,
                    headAngleRad, pinkScore, eyeScore, confidence);
        }

        public PigMatch(TargetType type, float x, float y, float slotLength, float slotWidth,
                        float bodyRadius, float headAngleRad,
                        float pinkScore, float eyeScore, float confidence) {
            this.type = type != null ? type : TargetType.PIG;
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
    private byte[] blueMask = new byte[0];
    private byte[] orangeMask = new byte[0];
    private byte[] visited = new byte[0];
    private int[] queue = new int[0];
    private int[] compBuf = new int[0];
    private int[] workRgb = new int[0];

    private void ensureCapacity(int size) {
        if (pinkMask.length < size) {
            pinkMask = new byte[size];
            darkMask = new byte[size];
            blueMask = new byte[size];
            orangeMask = new byte[size];
            visited = new byte[size];
            queue = new int[size];
            compBuf = new int[size];
            workRgb = new int[size];
        } else {
            java.util.Arrays.fill(visited, 0, size, (byte) 0);
        }
    }

    /**
     * Detect pigs and/or fish in an ARGB pixel array (0xAARRGGBB).
     */
    public DetectionResult detect(int[] argb, int width, int height, Config config) {
        long startNs = System.nanoTime();
        if (argb == null || width <= 0 || height <= 0 || argb.length < width * height) {
            return new DetectionResult(Collections.<PigMatch>emptyList(), 0, 0, 0, 1f);
        }
        if (config == null) {
            config = new Config();
        }
        if (!config.detectPigs && !config.detectFish) {
            return new DetectionResult(Collections.<PigMatch>emptyList(), 0, width, height, 1f);
        }

        // Resolve optional Region of Interest (ROI) crop in full-resolution pixel coordinates.
        int roiL = 0;
        int roiT = 0;
        int roiR = width;
        int roiB = height;
        if (config.hasRoiRect) {
            roiL = Math.max(0, Math.min(width - 1, config.roiLeft));
            roiT = Math.max(0, Math.min(height - 1, config.roiTop));
            roiR = Math.max(roiL + 1, Math.min(width, config.roiRight));
            roiB = Math.max(roiT + 1, Math.min(height, config.roiBottom));
        }
        int cropW = roiR - roiL;
        int cropH = roiB - roiT;
        if (cropW < 16 || cropH < 16) {
            return new DetectionResult(Collections.<PigMatch>emptyList(), 0, cropW, cropH, 1f);
        }

        int shortSide = Math.min(cropW, cropH);
        float scaleToWork = 1.0f;
        if (shortSide > config.targetShortSide && config.targetShortSide > 64) {
            scaleToWork = (float) config.targetShortSide / (float) shortSide;
        }
        int sw = Math.max(1, Math.round(cropW * scaleToWork));
        int sh = Math.max(1, Math.round(cropH * scaleToWork));
        float scaleX = (float) cropW / (float) sw;
        float scaleY = (float) cropH / (float) sh;
        float avgScale = 0.5f * (scaleX + scaleY);
        int total = sw * sh;

        ensureCapacity(total);

        // Pig thresholds
        final int pinkMinR, pinkMinG, pinkMinB, pinkMinRG, pinkMinRB, pinkMaxGBDiff;
        final int darkMaxR, darkMaxG, darkMaxB;
        final int eyeDeltaG, eyeDeltaB, minPupilHits;
        final float minElong, minFill, minPinkRing, minSidePink, minEyeRatio, maxEyeOtherRatio;

        // Fish thresholds
        final int blueMinB, blueMinBR, blueMinGR, blueMaxGBGap;
        final int orangeMinR, orangeMinG, orangeMaxG, orangeMaxB, orangeMinRG, orangeMinGB;
        final float fishMinElong, fishMaxElong, fishMinOrangeRatio, fishMinTailRatio, fishMinCreamRatio;

        switch (config.sensitivity) {
            case STRICT:
                pinkMinR = 165; pinkMinG = 95; pinkMinB = 80;
                pinkMinRG = 42; pinkMinRB = 52; pinkMaxGBDiff = 38;
                darkMaxR = 105; darkMaxG = 52; darkMaxB = 58;
                eyeDeltaG = 28; eyeDeltaB = 22; minPupilHits = 3;
                minElong = 2.8f; minFill = 0.52f;
                minPinkRing = 0.72f; minSidePink = 0.75f;
                minEyeRatio = 0.025f; maxEyeOtherRatio = 0.35f;

                blueMinB = 78; blueMinBR = 30; blueMinGR = 16; blueMaxGBGap = 24;
                orangeMinR = 178; orangeMinG = 70; orangeMaxG = 168; orangeMaxB = 108;
                orangeMinRG = 52; orangeMinGB = 30;
                fishMinElong = 1.65f; fishMaxElong = 6.5f;
                fishMinOrangeRatio = 0.045f; fishMinTailRatio = 0.06f; fishMinCreamRatio = 0.05f;
                break;
            case SENSITIVE:
                pinkMinR = 115; pinkMinG = 60; pinkMinB = 48;
                pinkMinRG = 22; pinkMinRB = 28; pinkMaxGBDiff = 62;
                darkMaxR = 132; darkMaxG = 74; darkMaxB = 80;
                eyeDeltaG = 14; eyeDeltaB = 12; minPupilHits = 1;
                minElong = 2.0f; minFill = 0.40f;
                minPinkRing = 0.52f; minSidePink = 0.60f;
                minEyeRatio = 0.012f; maxEyeOtherRatio = 0.55f;

                blueMinB = 54; blueMinBR = 14; blueMinGR = 5; blueMaxGBGap = 38;
                orangeMinR = 140; orangeMinG = 50; orangeMaxG = 185; orangeMaxB = 128;
                orangeMinRG = 34; orangeMinGB = 18;
                fishMinElong = 1.35f; fishMaxElong = 8.5f;
                fishMinOrangeRatio = 0.018f; fishMinTailRatio = 0.025f; fishMinCreamRatio = 0.02f;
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

                blueMinB = 64; blueMinBR = 20; blueMinGR = 8; blueMaxGBGap = 30;
                orangeMinR = 158; orangeMinG = 58; orangeMaxG = 178; orangeMaxB = 120;
                orangeMinRG = 42; orangeMinGB = 24;
                fishMinElong = 1.45f; fishMaxElong = 7.5f;
                fishMinOrangeRatio = 0.028f; fishMinTailRatio = 0.04f; fishMinCreamRatio = 0.03f;
                break;
        }

        // Pass 1: Downsample and classify pixels strictly inside the ROI crop.
        for (int wy = 0; wy < sh; wy++) {
            int sy = Math.min(roiB - 1, roiT + (int) ((wy + 0.5f) * scaleY));
            int srcRow = sy * width;
            int dstRow = wy * sw;
            for (int wx = 0; wx < sw; wx++) {
                int sx = Math.min(roiR - 1, roiL + (int) ((wx + 0.5f) * scaleX));
                int c = argb[srcRow + sx];
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                int idx = dstRow + wx;
                workRgb[idx] = c;

                if (config.detectPigs || (config.hasRoiRect && config.detectPigShapesInRoi)) {
                    int gbDiff = g >= b ? (g - b) : (b - g);
                    pinkMask[idx] = (r >= pinkMinR && g >= pinkMinG && b >= pinkMinB
                            && r > g + pinkMinRG && r > b + pinkMinRB
                            && gbDiff <= pinkMaxGBDiff) ? (byte) 1 : (byte) 0;
                    darkMask[idx] = (r <= darkMaxR && g <= darkMaxG && b <= darkMaxB
                            && r + 15 >= g) ? (byte) 1 : (byte) 0;
                }

                if (config.detectFish) {
                    // Pure green debug ring (#00E676) fails (b >= g - blueMaxGBGap).
                    blueMask[idx] = (b >= blueMinB && b > r + blueMinBR && g > r + blueMinGR
                            && b >= g - blueMaxGBGap) ? (byte) 1 : (byte) 0;
                    // Pig pink fails (g - b >= orangeMinGB); yellow overlay (#FFE600) fails (g <= orangeMaxG).
                    orangeMask[idx] = (r >= orangeMinR && g >= orangeMinG && g <= orangeMaxG
                            && b <= orangeMaxB && (r - g) >= orangeMinRG && (g - b) >= orangeMinGB)
                            ? (byte) 1 : (byte) 0;
                }
            }
        }

        List<PigMatch> keptPigs = Collections.emptyList();
        if (config.detectPigs) {
            keptPigs = detectPigsInternal(sw, sh, roiL, roiT, roiR, roiB, scaleX, scaleY, avgScale, config,
                    minElong, minFill, minPinkRing, minSidePink,
                    eyeDeltaG, eyeDeltaB, minEyeRatio, maxEyeOtherRatio, minPupilHits);
        }

        List<PigMatch> all = new ArrayList<>(keptPigs.size() + 16);
        all.addAll(keptPigs);

        // Run color-agnostic ROI pig-shape detection BEFORE fish detection so rainbow/teal
        // pigs that share a coin slot are claimed as pigs instead of false fish stripes.
        if (config.hasRoiRect && config.detectPigShapesInRoi) {
            List<PigMatch> shapes = detectPigShapesInternal(
                    sw, sh, roiL, roiT, roiR, roiB, scaleX, scaleY, avgScale, config, all);
            all.addAll(shapes);
        }

        if (config.detectFish) {
            java.util.Arrays.fill(visited, 0, total, (byte) 0);
            List<PigMatch> keptFish = detectFishInternal(sw, sh, roiL, roiT, roiR, roiB, scaleX, scaleY, avgScale, config,
                    fishMinElong, fishMaxElong, fishMinOrangeRatio, fishMinTailRatio, fishMinCreamRatio, all);
            all.addAll(keptFish);
        }

        Collections.sort(all, new Comparator<PigMatch>() {
            @Override
            public int compare(PigMatch a, PigMatch b) {
                return Float.compare(b.confidence, a.confidence);
            }
        });

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new DetectionResult(all, elapsedMs, sw, sh, avgScale);
    }

    private List<PigMatch> detectPigsInternal(int sw, int sh,
                                              int roiL, int roiT, int roiR, int roiB,
                                              float scaleX, float scaleY, float avgScale,
                                              Config config, float minElong, float minFill,
                                              float minPinkRing, float minSidePink,
                                              int eyeDeltaG, int eyeDeltaB,
                                              float minEyeRatio, float maxEyeOtherRatio, int minPupilHits) {
        int workShort = Math.min(sw, sh);
        int minSlotArea = Math.max(8, (int) (workShort * workShort * 0.000045f));
        float maxAreaFrac = config.hasRoiRect ? 0.045f : 0.009f;
        int maxSlotArea = Math.max(800, (int) (workShort * workShort * maxAreaFrac));
        float minSlotLen = Math.max(7.0f, workShort * 0.016f);
        float maxSlotLen = workShort * (config.hasRoiRect ? 0.55f : 0.32f);

        List<PigMatch> candidates = new ArrayList<>();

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

                    if (compSize > maxSlotArea) {
                        drainComponent(darkMask, sw, sh, qHead, qTail);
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

                float origX = roiL + (float) (cx * scaleX);
                float origY = roiT + (float) (cy * scaleY);
                if (origX < roiL || origX > roiR || origY < roiT || origY > roiB) {
                    continue;
                }
                if (isExcluded(config, origX, origY)) {
                    continue;
                }

                PcaShape shape = computePcaShape(sw, compSize, cx, cy);
                if (shape.elong < minElong || shape.elong > 16.0f) {
                    continue;
                }
                if (shape.rotLen < minSlotLen || shape.rotLen > maxSlotLen) {
                    continue;
                }
                float fill = compSize / (shape.rotLen * shape.rotWid);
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
                    float du = uf * shape.rotLen;
                    for (float vm : vMult) {
                        float dv = vm * shape.rotLen;
                        for (int s = -1; s <= 1; s += 2) {
                            int rx = Math.round((float) cx + du * shape.ux + (s * dv) * shape.vx);
                            int ry = Math.round((float) cy + du * shape.uy + (s * dv) * shape.vy);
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

                int bodyAvgR = (int) (sumBodyR / sideOk);
                int bodyAvgG = (int) (sumBodyG / sideOk);
                int bodyAvgB = (int) (sumBodyB / sideOk);

                int ringOk = 0;
                int ringTot = 0;
                float[] ringMults = {0.42f, 0.72f, 0.96f};
                for (float mult : ringMults) {
                    float rad = shape.rotLen * mult;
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

                int minEyeR = Math.max(150, bodyAvgR - 18);
                int minEyeG = Math.min(242, bodyAvgG + eyeDeltaG);
                int minEyeB = Math.min(238, bodyAvgB + eyeDeltaB);

                EyeStats posEye = measureEyeRegion(sw, sh, (float) cx, (float) cy,
                        shape.ux, shape.uy, shape.vx, shape.vy, shape.rotLen, +1f, minEyeR, minEyeG, minEyeB);
                EyeStats negEye = measureEyeRegion(sw, sh, (float) cx, (float) cy,
                        shape.ux, shape.uy, shape.vx, shape.vy, shape.rotLen, -1f, minEyeR, minEyeG, minEyeB);

                float bestEyeRatio = Math.max(posEye.whiteRatio, negEye.whiteRatio);
                float otherEyeRatio = Math.min(posEye.whiteRatio, negEye.whiteRatio);
                boolean headPositive = posEye.whiteRatio >= negEye.whiteRatio;
                int bestPupil = headPositive ? posEye.darkCount : negEye.darkCount;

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

                float tailSign = headPositive ? -1f : +1f;
                float rearPink = sampleTailPink(sw, sh, (float) cx, (float) cy,
                        shape.ux, shape.uy, shape.vx, shape.vy, shape.rotLen, tailSign);
                if (rearPink < 0.45f) {
                    continue;
                }

                float headAngle = (float) (headPositive ? shape.angleRad : shape.angleRad + Math.PI);
                float elongScore = clamp01(1.0f - Math.abs(shape.elong - 5.5f) / 6.0f);
                float eyeConf = clamp01(bestEyeRatio / 0.075f);
                float asymScore = bestEyeRatio > 0.001f ? clamp01(1.0f - otherEyeRatio / bestEyeRatio) : 0.0f;
                float confidence = config.requireEyes
                        ? clamp01(0.32f * pinkRing + 0.20f * sidePink + 0.14f * elongScore + 0.22f * eyeConf + 0.12f * asymScore)
                        : clamp01(0.45f * pinkRing + 0.30f * sidePink + 0.25f * elongScore);

                float slotLenOrig = shape.rotLen * avgScale;
                float slotWidOrig = shape.rotWid * avgScale;
                float bodyRadiusOrig = slotLenOrig * 1.65f;

                candidates.add(new PigMatch(
                        TargetType.PIG,
                        origX, origY,
                        slotLenOrig, slotWidOrig, bodyRadiusOrig,
                        headAngle, pinkRing, bestEyeRatio, confidence
                ));
            }
        }

        return applyNms(candidates, 1.85f);
    }

    private List<PigMatch> detectFishInternal(int sw, int sh,
                                              int roiL, int roiT, int roiR, int roiB,
                                              float scaleX, float scaleY, float avgScale,
                                              Config config, float minElong, float maxElong,
                                              float minOrangeRatio, float minTailOrangeRatio,
                                              float minCreamRatio, List<PigMatch> existingMatches) {
        int workShort = Math.min(sw, sh);
        int minBlueArea = Math.max(45, (int) (workShort * workShort * 0.00025f));
        float maxBlueFrac = config.hasRoiRect ? 0.45f : 0.25f;
        int maxBlueArea = Math.max(12000, (int) (workShort * workShort * maxBlueFrac));
        float minBlueLen = Math.max(14.0f, workShort * 0.032f);
        float maxBlueLen = Math.max(sw, sh) * 0.90f;

        List<PigMatch> candidates = new ArrayList<>();

        for (int wy = 0; wy < sh; wy++) {
            int row = wy * sw;
            for (int wx = 0; wx < sw; wx++) {
                int start = row + wx;
                if (blueMask[start] == 0 || visited[start] != 0) {
                    continue;
                }

                int qHead = 0;
                int qTail = 0;
                int compSize = 0;
                visited[start] = 1;
                queue[qTail++] = start;

                double sumX = 0, sumY = 0;
                while (qHead < qTail) {
                    int cur = queue[qHead++];
                    int cy = cur / sw;
                    int cx = cur - cy * sw;
                    if (compSize < compBuf.length) {
                        compBuf[compSize++] = cur;
                    }
                    sumX += cx;
                    sumY += cy;

                    if (compSize > maxBlueArea) {
                        drainComponent(blueMask, sw, sh, qHead, qTail);
                        break;
                    }

                    for (int d = 0; d < 8; d++) {
                        int nx = cx + DX8[d];
                        int ny = cy + DY8[d];
                        if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                            int ni = ny * sw + nx;
                            if (blueMask[ni] != 0 && visited[ni] == 0) {
                                visited[ni] = 1;
                                queue[qTail++] = ni;
                            }
                        }
                    }
                }

                if (compSize < minBlueArea || compSize > maxBlueArea) {
                    continue;
                }

                double cx = sumX / compSize;
                double cy = sumY / compSize;
                PcaShape shape = computePcaShape(sw, compSize, cx, cy);
                if (shape.elong < minElong || shape.elong > maxElong) {
                    continue;
                }
                if (shape.rotLen < minBlueLen || shape.rotLen > maxBlueLen) {
                    continue;
                }

                // Sample padded box around the blue body to locate orange fins/tail and cream belly.
                int uLim = Math.max(4, Math.round(shape.rotLen * 0.90f));
                int vLim = Math.max(4, Math.round(shape.rotLen * 0.56f));
                int step = Math.max(1, Math.round(shape.rotLen / 34.0f));

                int totalSamples = 0;
                int orangeTotal = 0;
                int orangePosU = 0, posUSamples = 0;
                int orangeNegU = 0, negUSamples = 0;
                int creamPosV = 0, posVSamples = 0;
                int creamNegV = 0, negVSamples = 0;
                int eyeDarkHits = 0;

                float tailCutU = shape.rotLen * 0.28f;
                float bellyMaxU = shape.rotLen * 0.45f;
                float bellyMinV = shape.rotWid * 0.14f;

                for (int du = -uLim; du <= uLim; du += step) {
                    float bx = (float) cx + du * shape.ux;
                    float by = (float) cy + du * shape.uy;
                    for (int dv = -vLim; dv <= vLim; dv += step) {
                        int rx = Math.round(bx + dv * shape.vx);
                        int ry = Math.round(by + dv * shape.vy);
                        if (rx < 0 || rx >= sw || ry < 0 || ry >= sh) {
                            continue;
                        }
                        int idx = ry * sw + rx;
                        totalSamples++;

                        boolean isOrange = orangeMask[idx] != 0;
                        if (isOrange) {
                            orangeTotal++;
                        }
                        if (du > tailCutU) {
                            posUSamples++;
                            if (isOrange) orangePosU++;
                        } else if (du < -tailCutU) {
                            negUSamples++;
                            if (isOrange) orangeNegU++;
                        }

                        int c = workRgb[idx];
                        int r = (c >>> 16) & 0xFF;
                        int g = (c >>> 8) & 0xFF;
                        int b = c & 0xFF;
                        if (r <= 65 && g <= 65 && b <= 75) {
                            eyeDarkHits++;
                        }
                        // Cream belly is bright warm ivory (tolerant of slight lighting shift).
                        boolean isCream = (r >= 155 && g >= 125 && b >= 85
                                && r >= g - 10 && g >= b + 6 && (r - b) <= 115);
                        if (Math.abs(du) <= bellyMaxU) {
                            if (dv > bellyMinV) {
                                posVSamples++;
                                if (isCream) creamPosV++;
                            } else if (dv < -bellyMinV) {
                                negVSamples++;
                                if (isCream) creamNegV++;
                            }
                        }
                    }
                }

                if (totalSamples < 16) {
                    continue;
                }

                float orangeRatio = (float) orangeTotal / (float) totalSamples;
                float posTailRatio = posUSamples > 0 ? ((float) orangePosU / (float) posUSamples) : 0f;
                float negTailRatio = negUSamples > 0 ? ((float) orangeNegU / (float) negUSamples) : 0f;
                float bestTailRatio = Math.max(posTailRatio, negTailRatio);

                if (orangeRatio < minOrangeRatio || bestTailRatio < minTailOrangeRatio) {
                    continue;
                }

                float posCreamRatio = posVSamples > 0 ? ((float) creamPosV / (float) posVSamples) : 0f;
                float negCreamRatio = negVSamples > 0 ? ((float) creamNegV / (float) negVSamples) : 0f;
                float bestCreamRatio = Math.max(posCreamRatio, negCreamRatio);
                if (bestCreamRatio < minCreamRatio) {
                    continue;
                }

                // Shift tap center slightly from the blue dorsal half toward the cream belly
                // so the click lands dead center in the full fish body.
                float bellySign = posCreamRatio >= negCreamRatio ? +1f : -1f;
                float shiftV = shape.rotWid * 0.24f * bellySign;
                float bodyCx = (float) cx + shiftV * shape.vx;
                float bodyCy = (float) cy + shiftV * shape.vy;

                float origX = roiL + bodyCx * scaleX;
                float origY = roiT + bodyCy * scaleY;
                if (origX < roiL || origX > roiR || origY < roiT || origY > roiB) {
                    continue;
                }
                if (isExcluded(config, origX, origY)) {
                    continue;
                }
                float fishLenOrig = shape.rotLen * avgScale;
                float fishWidOrig = shape.rotWid * avgScale;
                float bodyRadiusOrig = fishLenOrig * 0.56f;
                if (existingMatches != null && !existingMatches.isEmpty()
                        && overlapsPigEdge(existingMatches, origX, origY, bodyRadiusOrig)) {
                    continue;
                }

                // Tail end has much more orange (big forked tail); head end is the opposite side.
                boolean tailPositive = posTailRatio >= negTailRatio;
                float headAngle = (float) (tailPositive ? shape.angleRad + Math.PI : shape.angleRad);

                float orangeScore = clamp01(orangeRatio / 0.10f);
                float tailScore = clamp01(bestTailRatio / 0.18f);
                float creamScore = clamp01(bestCreamRatio / 0.24f);
                float elongScore = clamp01(1.0f - Math.abs(shape.elong - 3.3f) / 4.5f);
                float eyeBonus = eyeDarkHits >= 2 ? 1.0f : 0.6f;
                float confidence = clamp01(0.32f * orangeScore + 0.28f * tailScore
                        + 0.22f * creamScore + 0.12f * elongScore + 0.06f * eyeBonus);

                candidates.add(new PigMatch(
                        TargetType.FISH,
                        origX, origY,
                        fishLenOrig, fishWidOrig, bodyRadiusOrig,
                        headAngle, orangeRatio, bestCreamRatio, confidence
                ));
            }
        }

        return applyNms(candidates, 0.72f);
    }

    /**
     * Color-agnostic pig-like shape detector used strictly inside the user's ROI.
     *
     * Pass A (slot-on-body, any color): finds elongated dark bars surrounded by a uniform
     * foreground body distinct from the ROI background color — catches gold, blue, green,
     * purple, white, shaded, or glowing piggy banks even when pink/eye thresholds miss.
     *
     * Pass B (oval pig silhouette): estimates the ROI background color via a quantized RGB
     * histogram, segments foreground blobs, and accepts cohesive oval/pear shapes that do
     * not already contain an existing PIG/FISH/PIG_SHAPE match — catches pigs whose coin
     * slot is occluded, tilted, or washed out.
     */
    private List<PigMatch> detectPigShapesInternal(int sw, int sh,
                                                   int roiL, int roiT, int roiR, int roiB,
                                                   float scaleX, float scaleY, float avgScale,
                                                   Config config, List<PigMatch> existing) {
        int total = sw * sh;
        int workShort = Math.min(sw, sh);

        // Step 1: Estimate dominant ROI background RGB using a 16x16x16 quantized histogram.
        int[] hist = new int[4096];
        int step = Math.max(1, workShort / 80);
        for (int wy = 0; wy < sh; wy += step) {
            int row = wy * sw;
            for (int wx = 0; wx < sw; wx += step) {
                int c = workRgb[row + wx];
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                if (isOverlayDebugColor(r, g, b)) continue;
                int bin = ((r >>> 4) << 8) | ((g >>> 4) << 4) | (b >>> 4);
                hist[bin]++;
            }
        }
        int bestBin = 0;
        int bestCount = -1;
        for (int i = 0; i < 4096; i++) {
            if (hist[i] > bestCount) {
                bestCount = hist[i];
                bestBin = i;
            }
        }
        int modeR = ((bestBin >>> 8) & 0xF) * 16 + 8;
        int modeG = ((bestBin >>> 4) & 0xF) * 16 + 8;
        int modeB = (bestBin & 0xF) * 16 + 8;

        long sumBgR = 0, sumBgG = 0, sumBgB = 0;
        int bgSamples = 0;
        for (int wy = 0; wy < sh; wy += step) {
            int row = wy * sw;
            for (int wx = 0; wx < sw; wx += step) {
                int c = workRgb[row + wx];
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                int dr = r - modeR, dg = g - modeG, db = b - modeB;
                if (dr * dr + dg * dg + db * db <= 32 * 32) {
                    sumBgR += r;
                    sumBgG += g;
                    sumBgB += b;
                    bgSamples++;
                }
            }
        }
        int bgR = bgSamples > 0 ? (int) (sumBgR / bgSamples) : modeR;
        int bgG = bgSamples > 0 ? (int) (sumBgG / bgSamples) : modeG;
        int bgB = bgSamples > 0 ? (int) (sumBgB / bgSamples) : modeB;
        int bgLum = (bgR * 299 + bgG * 587 + bgB * 114) / 1000;

        // Build list of already found matches so we don't duplicate them.
        List<PigMatch> known = new ArrayList<>(existing);
        List<PigMatch> shapeMatches = new ArrayList<>();

        // Step 2 (Pass A): Color-agnostic elongated dark coin slot surrounded by any cohesive foreground body.
        java.util.Arrays.fill(visited, 0, total, (byte) 0);
        int minSlotArea = Math.max(8, (int) (workShort * workShort * 0.000045f));
        int maxSlotArea = Math.max(800, (int) (workShort * workShort * 0.045f));
        float minSlotLen = Math.max(7.0f, workShort * 0.016f);
        float maxSlotLen = workShort * 0.55f;

        float minElongA = config.sensitivity == Sensitivity.STRICT ? 2.6f : (config.sensitivity == Sensitivity.SENSITIVE ? 1.9f : 2.15f);
        float minFillA = config.sensitivity == Sensitivity.STRICT ? 0.50f : (config.sensitivity == Sensitivity.SENSITIVE ? 0.38f : 0.44f);

        for (int wy = 1; wy < sh - 1; wy++) {
            int row = wy * sw;
            for (int wx = 1; wx < sw - 1; wx++) {
                int start = row + wx;
                if (darkMask[start] == 0 || visited[start] != 0) continue;

                int qHead = 0, qTail = 0, compSize = 0;
                visited[start] = 1;
                queue[qTail++] = start;
                double sumX = 0, sumY = 0;
                boolean touchesBorder = false;

                while (qHead < qTail) {
                    int cur = queue[qHead++];
                    int cy = cur / sw;
                    int cx = cur - cy * sw;
                    if (cx == 0 || cy == 0 || cx == sw - 1 || cy == sh - 1) touchesBorder = true;
                    if (compSize < compBuf.length) compBuf[compSize++] = cur;
                    sumX += cx;
                    sumY += cy;
                    if (compSize > maxSlotArea) {
                        drainComponent(darkMask, sw, sh, qHead, qTail);
                        break;
                    }
                    for (int d = 0; d < 8; d++) {
                        int nx = cx + DX8[d], ny = cy + DY8[d];
                        if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                            int ni = ny * sw + nx;
                            if (darkMask[ni] != 0 && visited[ni] == 0) {
                                visited[ni] = 1;
                                queue[qTail++] = ni;
                            }
                        }
                    }
                }
                if (touchesBorder || compSize < minSlotArea || compSize > maxSlotArea) continue;

                double cx = sumX / compSize;
                double cy = sumY / compSize;
                float origX = roiL + (float) (cx * scaleX);
                float origY = roiT + (float) (cy * scaleY);
                if (origX < roiL || origX > roiR || origY < roiT || origY > roiB) continue;
                if (isExcluded(config, origX, origY)) continue;

                PcaShape shape = computePcaShape(sw, compSize, cx, cy);
                if (shape.elong < minElongA || shape.elong > 14.0f) continue;
                if (shape.rotLen < minSlotLen || shape.rotLen > maxSlotLen) continue;
                float fill = compSize / (shape.rotLen * shape.rotWid);
                if (fill < minFillA) continue;

                float bodyRadiusOrig = shape.rotLen * 1.65f * avgScale;
                if (overlapsAny(known, origX, origY, bodyRadiusOrig * 0.85f)) continue;

                // Measure perpendicular flank color relative to ROI background (any color allowed!).
                int flankTot = 0, fgFlank = 0;
                long sR = 0, sG = 0, sB = 0;
                float[] uFrac = {-0.30f, -0.10f, 0.10f, 0.30f};
                float[] vMult = {0.26f, 0.45f, 0.68f};
                for (float uf : uFrac) {
                    float du = uf * shape.rotLen;
                    for (float vm : vMult) {
                        float dv = vm * shape.rotLen;
                        for (int s = -1; s <= 1; s += 2) {
                            int rx = Math.round((float) cx + du * shape.ux + (s * dv) * shape.vx);
                            int ry = Math.round((float) cy + du * shape.uy + (s * dv) * shape.vy);
                            if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                                int c = workRgb[ry * sw + rx];
                                int r = (c >>> 16) & 0xFF, g = (c >>> 8) & 0xFF, b = c & 0xFF;
                                if (isOverlayDebugColor(r, g, b)) continue;
                                flankTot++;
                                int lum = (r * 299 + g * 587 + b * 114) / 1000;
                                int distBg = colorDist(r, g, b, bgR, bgG, bgB);
                                if (lum >= bgLum + 26 && distBg >= 36) {
                                    fgFlank++;
                                    sR += r; sG += g; sB += b;
                                }
                            }
                        }
                    }
                }
                if (flankTot < 8 || fgFlank == 0) continue;
                float fgFlankRatio = (float) fgFlank / (float) flankTot;
                if (fgFlankRatio < 0.66f) continue;

                int bodyR = (int) (sR / fgFlank);
                int bodyG = (int) (sG / fgFlank);
                int bodyB = (int) (sB / fgFlank);
                int bodyLum = (bodyR * 299 + bodyG * 587 + bodyB * 114) / 1000;
                if (bodyLum < bgLum + 32) continue;

                // Verify surround rings share the same cohesive body color.
                int ringTot = 0, ringCohesive = 0;
                float[] ringMults = {0.42f, 0.72f, 0.96f};
                for (float mult : ringMults) {
                    float rad = shape.rotLen * mult;
                    for (int k = 0; k < RING_ANGLES; k++) {
                        int rx = Math.round((float) cx + rad * COS_RING[k]);
                        int ry = Math.round((float) cy + rad * SIN_RING[k]);
                        if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                            int c = workRgb[ry * sw + rx];
                            int r = (c >>> 16) & 0xFF, g = (c >>> 8) & 0xFF, b = c & 0xFF;
                            if (isOverlayDebugColor(r, g, b)) continue;
                            ringTot++;
                            int lum = (r * 299 + g * 587 + b * 114) / 1000;
                            // Any foreground body pixel brighter than background counts (supports rainbow/striped pigs too!).
                            if (lum >= bgLum + 22 && colorDist(r, g, b, bgR, bgG, bgB) >= 30) {
                                ringCohesive++;
                            }
                        }
                    }
                }
                float ringRatio = ringTot > 0 ? ((float) ringCohesive / (float) ringTot) : 0f;
                if (ringRatio < 0.56f) continue;

                float elongScore = clamp01(1.0f - Math.abs(shape.elong - 5.2f) / 6.0f);
                float conf = clamp01(0.45f * ringRatio + 0.35f * fgFlankRatio + 0.20f * elongScore);
                PigMatch match = new PigMatch(
                        TargetType.PIG_SHAPE,
                        origX, origY,
                        shape.rotLen * avgScale, shape.rotWid * avgScale, bodyRadiusOrig,
                        shape.angleRad, ringRatio, fgFlankRatio, conf
                );
                shapeMatches.add(match);
                known.add(match);
            }
        }

        // Step 3 (Pass B): Color-agnostic foreground blob silhouette (catches occluded-slot / tilted pigs).
        // Reuse pinkMask as temporary foreground mask (already done with pig pass!).
        int fgDistThresh = config.sensitivity == Sensitivity.STRICT ? 52 : (config.sensitivity == Sensitivity.SENSITIVE ? 34 : 42);
        int fgLumDelta = config.sensitivity == Sensitivity.STRICT ? 40 : (config.sensitivity == Sensitivity.SENSITIVE ? 24 : 32);
        for (int i = 0; i < total; i++) {
            int c = workRgb[i];
            int r = (c >>> 16) & 0xFF, g = (c >>> 8) & 0xFF, b = c & 0xFF;
            if (isOverlayDebugColor(r, g, b)) {
                pinkMask[i] = 0;
                continue;
            }
            int lum = (r * 299 + g * 587 + b * 114) / 1000;
            int distBg = colorDist(r, g, b, bgR, bgG, bgB);
            pinkMask[i] = (lum >= bgLum + fgLumDelta && distBg >= fgDistThresh) ? (byte) 1 : (byte) 0;
        }

        java.util.Arrays.fill(visited, 0, total, (byte) 0);
        int minBlobArea = Math.max(180, (int) (workShort * workShort * 0.0055f));
        int maxBlobArea = (int) (total * 0.55f);

        for (int wy = 0; wy < sh; wy++) {
            int row = wy * sw;
            for (int wx = 0; wx < sw; wx++) {
                int start = row + wx;
                if (pinkMask[start] == 0 || visited[start] != 0) continue;

                int qHead = 0, qTail = 0, compSize = 0;
                visited[start] = 1;
                queue[qTail++] = start;
                double sumX = 0, sumY = 0;
                int minX = wx, maxX = wx, minY = wy, maxY = wy;

                while (qHead < qTail) {
                    int cur = queue[qHead++];
                    int cy = cur / sw;
                    int cx = cur - cy * sw;
                    if (compSize < compBuf.length) compBuf[compSize++] = cur;
                    sumX += cx;
                    sumY += cy;
                    if (cx < minX) minX = cx;
                    if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy;
                    if (cy > maxY) maxY = cy;
                    if (compSize > maxBlobArea) {
                        drainComponent(pinkMask, sw, sh, qHead, qTail);
                        break;
                    }
                    for (int d = 0; d < 8; d++) {
                        int nx = cx + DX8[d], ny = cy + DY8[d];
                        if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                            int ni = ny * sw + nx;
                            if (pinkMask[ni] != 0 && visited[ni] == 0) {
                                visited[ni] = 1;
                                queue[qTail++] = ni;
                            }
                        }
                    }
                }
                if (compSize < minBlobArea || compSize > maxBlobArea) continue;

                double cx = sumX / compSize;
                double cy = sumY / compSize;
                float origX = roiL + (float) (cx * scaleX);
                float origY = roiT + (float) (cy * scaleY);
                if (origX < roiL || origX > roiR || origY < roiT || origY > roiB) continue;
                if (isExcluded(config, origX, origY)) continue;

                // Skip blobs that already contain a detected PIG, FISH, or Pass-A PIG_SHAPE.
                float boxL = roiL + minX * scaleX;
                float boxT = roiT + minY * scaleY;
                float boxR = roiL + maxX * scaleX;
                float boxB = roiT + maxY * scaleY;
                boolean alreadyCovered = false;
                for (PigMatch k : known) {
                    if (k.x >= boxL - 8f && k.x <= boxR + 8f && k.y >= boxT - 8f && k.y <= boxB + 8f) {
                        alreadyCovered = true;
                        break;
                    }
                }
                if (alreadyCovered) continue;

                PcaShape shape = computePcaShape(sw, compSize, cx, cy);
                // Top-down piggy bank body silhouette: rounded oval/pear (not a thin bar or tiny dot).
                if (shape.elong < 1.05f || shape.elong > 2.45f) continue;
                float fill = compSize / (shape.rotLen * shape.rotWid);
                if (fill < 0.54f) continue;

                float bodyRadiusOrig = Math.max(shape.rotLen, shape.rotWid) * 0.48f * avgScale;
                if (overlapsAny(known, origX, origY, bodyRadiusOrig * 1.1f)) continue;
                // Avoid flagging pure uniform flat UI rectangles with no internal texture/eyes/slot.
                int darkInside = 0;
                int insideSamples = 0;
                int insideStep = Math.max(1, (int) (shape.rotWid / 18f));
                int halfU = Math.max(2, (int) (shape.rotLen * 0.42f));
                int halfV = Math.max(2, (int) (shape.rotWid * 0.42f));
                for (int du = -halfU; du <= halfU; du += insideStep) {
                    float bx = (float) cx + du * shape.ux;
                    float by = (float) cy + du * shape.uy;
                    for (int dv = -halfV; dv <= halfV; dv += insideStep) {
                        int rx = Math.round(bx + dv * shape.vx);
                        int ry = Math.round(by + dv * shape.vy);
                        if (rx >= 0 && rx < sw && ry >= 0 && ry < sh) {
                            insideSamples++;
                            int c = workRgb[ry * sw + rx];
                            int r = (c >>> 16) & 0xFF, g = (c >>> 8) & 0xFF, b = c & 0xFF;
                            int lum = (r * 299 + g * 587 + b * 114) / 1000;
                            if (lum <= 95) darkInside++;
                        }
                    }
                }
                // A pig silhouette has dark nostrils/pupils/slot shadow inside (unlike a plain pastel sticker).
                if (insideSamples > 0 && darkInside < 1 && config.sensitivity != Sensitivity.SENSITIVE) {
                    continue;
                }

                float elongScore = clamp01(1.0f - Math.abs(shape.elong - 1.52f) / 1.4f);
                float fillScore = clamp01((fill - 0.48f) / 0.30f);
                float conf = clamp01(0.42f * elongScore + 0.40f * fillScore + (darkInside >= 2 ? 0.18f : 0.06f));

                PigMatch match = new PigMatch(
                        TargetType.PIG_SHAPE,
                        origX, origY,
                        shape.rotLen * 0.32f * avgScale,
                        shape.rotWid * 0.14f * avgScale,
                        bodyRadiusOrig,
                        shape.angleRad,
                        fill,
                        elongScore,
                        conf
                );
                shapeMatches.add(match);
                known.add(match);
            }
        }

        return shapeMatches;
    }

    private static boolean overlapsAny(List<PigMatch> list, float x, float y, float radius) {
        float r2 = radius * radius;
        for (PigMatch m : list) {
            float dx = x - m.x;
            float dy = y - m.y;
            float d2 = dx * dx + dy * dy;
            float comb = Math.max(radius, m.bodyRadius * 0.72f);
            if (d2 <= comb * comb || d2 <= r2) {
                return true;
            }
        }
        return false;
    }

    /** Reject tiny fish candidates sitting directly on the colored rim/hat/tail of a detected pig. */
    private static boolean overlapsPigEdge(List<PigMatch> pigs, float fx, float fy, float fishRad) {
        for (PigMatch p : pigs) {
            float dx = fx - p.x;
            float dy = fy - p.y;
            float maxDist = p.bodyRadius * 1.08f;
            if (fishRad < p.bodyRadius * 0.85f && dx * dx + dy * dy <= maxDist * maxDist) {
                return true;
            }
        }
        return false;
    }

    private static int colorDist(int r1, int g1, int b1, int r2, int g2, int b2) {
        int dr = r1 - r2;
        int dg = g1 - g2;
        int db = b1 - b2;
        return (int) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    /** Reject our own bright green/lime/yellow debug overlay colors so they never become foreground blobs. */
    private static boolean isOverlayDebugColor(int r, int g, int b) {
        // Pure green #00E676
        if (g >= 185 && r <= 65 && b >= 70 && b <= 165) return true;
        // Bright lime #76FF03 / #C6FF00
        if (g >= 210 && b <= 60 && r >= 80) return true;
        // Bright yellow #FFE600
        if (r >= 220 && g >= 200 && b <= 55) return true;
        return false;
    }

    private void drainComponent(byte[] mask, int sw, int sh, int qHead, int qTail) {
        while (qHead < qTail) {
            int c2 = queue[qHead++];
            int y2 = c2 / sw;
            int x2 = c2 - y2 * sw;
            for (int d = 0; d < 8; d++) {
                int nx = x2 + DX8[d];
                int ny = y2 + DY8[d];
                if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                    int ni = ny * sw + nx;
                    if (mask[ni] != 0 && visited[ni] == 0) {
                        visited[ni] = 1;
                        queue[qTail++] = ni;
                    }
                }
            }
        }
    }

    private static final class PcaShape {
        final float angleRad;
        final float ux, uy, vx, vy;
        final float elong;
        final float rotLen, rotWid;

        PcaShape(float angleRad, float ux, float uy, float vx, float vy,
                 float elong, float rotLen, float rotWid) {
            this.angleRad = angleRad;
            this.ux = ux;
            this.uy = uy;
            this.vx = vx;
            this.vy = vy;
            this.elong = elong;
            this.rotLen = rotLen;
            this.rotWid = rotWid;
        }
    }

    private PcaShape computePcaShape(int sw, int compSize, double cx, double cy) {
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

        double angle = 0.5 * Math.atan2(2.0 * mxy, mxx - myy);
        float ux = (float) Math.cos(angle);
        float uy = (float) Math.sin(angle);
        float vx = -uy;
        float vy = ux;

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
        return new PcaShape((float) angle, ux, uy, vx, vy, elong,
                (maxU - minU) + 1.0f, (maxV - minV) + 1.0f);
    }

    private List<PigMatch> applyNms(List<PigMatch> candidates, float distFactor) {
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
                float minDist = Math.min(cand.slotLength, k.slotLength) * distFactor;
                if (dx * dx + dy * dy < minDist * minDist) {
                    suppressed = true;
                    break;
                }
            }
            if (!suppressed) {
                kept.add(cand);
            }
        }
        return kept;
    }

    private static boolean isExcluded(Config config, float x, float y) {
        return config.hasExcludeRect
                && x >= config.excludeLeft && x <= config.excludeRight
                && y >= config.excludeTop && y <= config.excludeBottom;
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
