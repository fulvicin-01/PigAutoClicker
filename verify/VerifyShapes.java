import com.pigautoclicker.app.PigDetector;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class VerifyShapes {
    static BufferedImage recolorPig(BufferedImage src, int x0, int y0, int w, int h,
                                    double rMul, double gMul, double bMul, boolean eraseSlot) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = src.getRGB(x0 + x, y0 + y);
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                // Only recolor the pink pig body/ears/snout (leave wood, eyes, and dark slot)
                boolean isPig = (r >= 135 && g >= 74 && b >= 58 && r > g + 28 && r > b + 35);
                boolean isSlot = (r <= 110 && g <= 55 && b <= 65 && x >= w * 0.35 && x <= w * 0.65 && y >= h * 0.38 && y <= h * 0.72);
                if (eraseSlot && isSlot) {
                    r = (int) Math.min(255, 225 * rMul);
                    g = (int) Math.min(255, 160 * gMul);
                    b = (int) Math.min(255, 145 * bMul);
                } else if (isPig) {
                    double lum = (r * 0.299 + g * 0.587 + b * 0.114) / 200.0;
                    r = Math.min(255, Math.max(0, (int) (lum * 225 * rMul)));
                    g = Math.min(255, Math.max(0, (int) (lum * 168 * gMul)));
                    b = Math.min(255, Math.max(0, (int) (lum * 150 * bMul)));
                }
                dst.setRGB(x, y, (0xFF << 24) | (r << 16) | (g << 8) | b);
            }
        }
        return dst;
    }

    static BufferedImage pasteOval(BufferedImage canvas, BufferedImage patch, int dx, int dy) {
        Graphics2D g = canvas.createGraphics();
        int w = patch.getWidth(), h = patch.getHeight();
        g.setClip(new Ellipse2D.Float(dx + 8, dy + 8, w - 16, h - 16));
        g.drawImage(patch, dx, dy, null);
        g.dispose();
        return canvas;
    }

    static void printRes(String name, PigDetector.DetectionResult r) {
        int pigs = 0, fish = 0, shapes = 0;
        for (PigDetector.PigMatch m : r.matches) {
            if (m.type == PigDetector.TargetType.PIG) pigs++;
            else if (m.type == PigDetector.TargetType.FISH) fish++;
            else shapes++;
        }
        System.out.printf("  %-26s: PIG=%d FISH=%d SHAPE=%d total=%d (%dms)%n",
                name, pigs, fish, shapes, r.matches.size(), r.elapsedMs);
    }

    public static void main(String[] args) throws Exception {
        BufferedImage pigImg = ImageIO.read(new File(args[0]));
        BufferedImage fishImg = ImageIO.read(new File(args[1]));
        PigDetector d = new PigDetector();

        // 1. Original pig image with full ROI
        {
            int w = pigImg.getWidth(), h = pigImg.getHeight();
            int[] argb = pigImg.getRGB(0, 0, w, h, null, 0, w);
            PigDetector.Config c = new PigDetector.Config();
            c.hasRoiRect = true; c.roiLeft = 0; c.roiTop = 0; c.roiRight = w; c.roiBottom = h;
            printRes("Orig 13 pigs (ROI full)", d.detect(argb, w, h, c));
        }

        // 2. Empty wood strip ROI
        {
            int w = pigImg.getWidth(), h = pigImg.getHeight();
            int[] argb = pigImg.getRGB(0, 0, w, h, null, 0, w);
            PigDetector.Config c = new PigDetector.Config();
            c.hasRoiRect = true; c.roiLeft = 200; c.roiTop = 0; c.roiRight = 560; c.roiBottom = 150;
            printRes("Empty wood ROI", d.detect(argb, w, h, c));
        }

        // 3. Synthetic board with 6 unusual-color / slot-erased pigs inside an ROI!
        BufferedImage board = new BufferedImage(900, 650, BufferedImage.TYPE_INT_ARGB);
        Graphics2D bg = board.createGraphics();
        bg.setColor(new Color(80, 50, 36));
        bg.fillRect(0, 0, 900, 650);
        bg.dispose();
        // Crop top-left pig from pigImg: roughly x=55..205, y=195..425 (150x230)
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 1.05, 1.15, 0.35, false), 60, 70);   // Gold pig
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 0.42, 0.90, 1.45, false), 260, 70);  // Blue pig
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 0.85, 0.65, 1.35, false), 460, 70);  // Purple pig
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 1.02, 1.38, 1.50, false), 660, 70);  // White/silver pig
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 0.50, 1.15, 0.55, false), 160, 340); // Green pig
        pasteOval(board, recolorPig(pigImg, 55, 195, 150, 230, 1.00, 1.00, 1.00, true),  410, 340); // Pink pig w/ erased slot!
        // Also place a thin flat UI bar (should be ignored) and a debug green ring (should be ignored)
        Graphics2D dg = board.createGraphics();
        dg.setColor(new Color(220, 220, 220));
        dg.fillRect(650, 360, 180, 16);
        dg.setStroke(new BasicStroke(6f));
        dg.setColor(new Color(0, 230, 118));
        dg.drawOval(650, 420, 150, 150);
        dg.dispose();

        int bw = board.getWidth(), bh = board.getHeight();
        int[] bArgb = board.getRGB(0, 0, bw, bh, null, 0, bw);
        PigDetector.Config cfg = new PigDetector.Config();
        cfg.hasRoiRect = true; cfg.roiLeft = 20; cfg.roiTop = 20; cfg.roiRight = 880; cfg.roiBottom = 630;
        cfg.detectPigShapesInRoi = true;
        PigDetector.DetectionResult sr = d.detect(bArgb, bw, bh, cfg);
        printRes("6 variant pigs + decoys", sr);

        // Save annotated visualization
        BufferedImage out = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(board, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{10f, 6f}, 0f));
        g.setColor(Color.WHITE);
        g.drawRect(20, 20, 860, 610);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        int idx = 1;
        for (PigDetector.PigMatch m : sr.matches) {
            Color c = m.type == PigDetector.TargetType.PIG ? new Color(0, 230, 118)
                    : (m.type == PigDetector.TargetType.FISH ? new Color(255, 230, 0) : new Color(118, 255, 3));
            g.setColor(c);
            if (m.type == PigDetector.TargetType.PIG_SHAPE) {
                g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[]{10f, 6f}, 0f));
            } else {
                g.setStroke(new BasicStroke(4f));
            }
            float rad = m.bodyRadius;
            g.drawOval(Math.round(m.x - rad), Math.round(m.y - rad), Math.round(rad * 2), Math.round(rad * 2));
            g.fillOval(Math.round(m.x - 5), Math.round(m.y - 5), 10, 10);
            String tag = String.format("#%d %s %.0f%%", idx++,
                    m.type == PigDetector.TargetType.PIG ? "P" : (m.type == PigDetector.TargetType.FISH ? "F" : "S"),
                    m.confidence * 100f);
            g.setColor(new Color(0, 0, 0, 195));
            g.fillRoundRect(Math.round(m.x - 42), Math.round(m.y - rad - 26), 84, 22, 6, 6);
            g.setColor(c);
            g.drawString(tag, Math.round(m.x - 36), Math.round(m.y - rad - 9));
        }
        g.dispose();
        ImageIO.write(out, "png", new File(args[2]));

        // 4. Combined scene (13 pigs + 2 fish) inside ROI
        BufferedImage combined = VerifyBoth.makeCombined(pigImg, fishImg);
        int cw = combined.getWidth(), ch = combined.getHeight();
        int[] cArgb = combined.getRGB(0, 0, cw, ch, null, 0, cw);
        PigDetector.Config cc = new PigDetector.Config();
        cc.hasRoiRect = true; cc.roiLeft = 0; cc.roiTop = 0; cc.roiRight = cw; cc.roiBottom = ch;
        printRes("Combined 13P+2F (ROI)", d.detect(cArgb, cw, ch, cc));
    }
}
