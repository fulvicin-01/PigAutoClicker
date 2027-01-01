import com.pigautoclicker.app.PigDetector;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class VerifyBoth {
    static PigDetector.DetectionResult run(BufferedImage img, PigDetector d, PigDetector.Config c) {
        int w = img.getWidth(), h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        return d.detect(argb, w, h, c);
    }

    static int count(PigDetector.DetectionResult r, PigDetector.TargetType t) {
        int n = 0;
        for (PigDetector.PigMatch m : r.matches) if (m.type == t) n++;
        return n;
    }

    static BufferedImage scale(BufferedImage src, double f) {
        int nw = Math.max(16, (int) Math.round(src.getWidth() * f));
        int nh = Math.max(16, (int) Math.round(src.getHeight() * f));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    static BufferedImage flipH(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.drawImage(src, w, 0, 0, h, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    static BufferedImage rotate(BufferedImage src, double deg) {
        double rad = Math.toRadians(deg);
        int w = src.getWidth(), h = src.getHeight();
        int nw = (int) Math.ceil(Math.abs(w * Math.cos(rad)) + Math.abs(h * Math.sin(rad)));
        int nh = (int) Math.ceil(Math.abs(w * Math.sin(rad)) + Math.abs(h * Math.cos(rad)));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.setColor(new Color(45, 28, 18));
        g.fillRect(0, 0, nw, nh);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        AffineTransform at = new AffineTransform();
        at.translate(nw / 2.0, nh / 2.0);
        at.rotate(rad);
        at.translate(-w / 2.0, -h / 2.0);
        g.drawImage(src, at, null);
        g.dispose();
        return dst;
    }

    static BufferedImage adjust(BufferedImage src, double rm, double gm, double bm) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = src.getRGB(x, y);
                int r = Math.min(255, Math.max(0, (int) (((c >> 16) & 255) * rm)));
                int g = Math.min(255, Math.max(0, (int) (((c >> 8) & 255) * gm)));
                int b = Math.min(255, Math.max(0, (int) ((c & 255) * bm)));
                dst.setRGB(x, y, (0xFF << 24) | (r << 16) | (g << 8) | b);
            }
        }
        return dst;
    }

    static BufferedImage stripYellowCircle(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = src.getRGB(x, y);
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                // Replace the hand-drawn yellow circle pixels with wood brown
                if (r > 130 && g > 120 && b < 130 && Math.abs(r - g) < 40 && g - b > 35) {
                    dst.setRGB(x, y, new Color(75, 48, 34).getRGB());
                } else {
                    dst.setRGB(x, y, c);
                }
            }
        }
        return dst;
    }

    static BufferedImage annotate(BufferedImage img, PigDetector.DetectionResult res) {
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif", Font.BOLD, Math.max(13, img.getWidth() / 48)));
        int i = 1;
        for (PigDetector.PigMatch m : res.matches) {
            boolean isFish = m.type == PigDetector.TargetType.FISH;
            Color ringColor = isFish ? new Color(255, 230, 0) : new Color(0, 230, 118);
            Color arrowColor = new Color(198, 255, 0);
            float rad = m.bodyRadius;
            g.setColor(ringColor);
            g.setStroke(new BasicStroke(Math.max(3f, img.getWidth() / 240f)));
            g.drawOval(Math.round(m.x - rad), Math.round(m.y - rad), Math.round(rad * 2), Math.round(rad * 2));
            float ax = m.x + (float) Math.cos(m.headAngleRad) * (rad * 0.92f);
            float ay = m.y + (float) Math.sin(m.headAngleRad) * (rad * 0.92f);
            g.setColor(arrowColor);
            g.drawLine(Math.round(m.x), Math.round(m.y), Math.round(ax), Math.round(ay));
            g.fillOval(Math.round(ax - 5), Math.round(ay - 5), 10, 10);
            g.setColor(ringColor);
            g.fillOval(Math.round(m.x - 4), Math.round(m.y - 4), 8, 8);
            String label = String.format("#%d %s %.0f%%", i++, isFish ? "F" : "P", m.confidence * 100f);
            int lw = Math.max(66, label.length() * 10);
            int ly = Math.round(m.y - rad - 8);
            if (ly < 24) ly = Math.round(m.y + rad + 22);
            g.setColor(new Color(0, 0, 0, 190));
            g.fillRoundRect(Math.round(m.x - lw / 2f), ly - 18, lw, 22, 6, 6);
            g.setColor(ringColor);
            g.drawString(label, Math.round(m.x - lw / 2f + 6), ly - 2);
        }
        g.dispose();
        return out;
    }

    static BufferedImage makeDecoyWithOverlays() {
        BufferedImage img = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(62, 40, 26));
        g.fillRect(0, 0, 800, 600);
        // Solid blue UI button (no orange fins, no cream belly)
        g.setColor(new Color(40, 120, 165));
        g.fillRoundRect(60, 60, 220, 80, 16, 16);
        // Orange circle (no blue back)
        g.setColor(new Color(230, 120, 50));
        g.fillOval(360, 60, 100, 100);
        // Our own debug overlay colors!
        g.setStroke(new BasicStroke(6f));
        g.setColor(new Color(0, 230, 118));
        g.drawOval(100, 260, 180, 180);
        g.setColor(new Color(255, 230, 0));
        g.drawOval(340, 260, 180, 180);
        g.setColor(new Color(198, 255, 0));
        g.drawLine(430, 350, 510, 310);
        g.dispose();
        return img;
    }

    static BufferedImage makeCombined(BufferedImage pigImg, BufferedImage fishImg) {
        BufferedImage out = new BufferedImage(pigImg.getWidth(), pigImg.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(pigImg, 0, 0, null);
        // Crop tightly around the fish (x:48..332, y:80..275) with rounded alpha mask & no yellow circle
        BufferedImage cleanFish = stripYellowCircle(fishImg);
        BufferedImage patch = new BufferedImage(260, 180, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = patch.createGraphics();
        pg.setClip(new java.awt.geom.Ellipse2D.Float(10, 8, 240, 164));
        pg.drawImage(cleanFish, 0, 0, 260, 180, 58, 92, 318, 272, null);
        pg.dispose();
        // Paste Fish #1 in empty center-left area
        g.drawImage(scale(patch, 0.78), 220, 370, null);
        // Paste Fish #2 mirrored & rotated in lower-center area
        AffineTransform at = new AffineTransform();
        at.translate(310, 880);
        at.rotate(Math.toRadians(15));
        at.scale(-0.62, 0.62);
        at.translate(-130, -90);
        g.drawImage(patch, at, null);
        g.dispose();
        return out;
    }

    public static void main(String[] args) throws Exception {
        BufferedImage pigImg = ImageIO.read(new File(args[0]));
        BufferedImage fishImg = ImageIO.read(new File(args[1]));
        PigDetector d = new PigDetector();

        System.out.println("=== Preset Checks ===");
        for (PigDetector.Sensitivity s : PigDetector.Sensitivity.values()) {
            PigDetector.Config c = new PigDetector.Config();
            c.sensitivity = s;
            PigDetector.DetectionResult pr = run(pigImg, d, c);
            PigDetector.DetectionResult fr = run(fishImg, d, c);
            System.out.printf("  [%s] PigImg -> pigs=%d fish=%d (%dms) | FishImg -> pigs=%d fish=%d (%dms)%n",
                    s, count(pr, PigDetector.TargetType.PIG), count(pr, PigDetector.TargetType.FISH), pr.elapsedMs,
                    count(fr, PigDetector.TargetType.PIG), count(fr, PigDetector.TargetType.FISH), fr.elapsedMs);
        }

        PigDetector.Config c = new PigDetector.Config();
        c.sensitivity = PigDetector.Sensitivity.BALANCED;
        BufferedImage noYellow = stripYellowCircle(fishImg);

        System.out.println("\n=== Fish Stress Tests (BALANCED) ===");
        String[] names = {"No yellow circle", "Scale 0.45x", "Scale 0.7x", "Scale 1.5x",
                "Rotate 37°", "Rotate 90°", "Rotate 180°", "Mirror H",
                "Darker 0.78x", "Brighter 1.15x", "Warm tint"};
        BufferedImage[] tests = {
                noYellow, scale(noYellow, 0.45), scale(noYellow, 0.7), scale(noYellow, 1.5),
                rotate(noYellow, 37), rotate(noYellow, 90), rotate(noYellow, 180), flipH(noYellow),
                adjust(noYellow, 0.78, 0.78, 0.78), adjust(noYellow, 1.15, 1.15, 1.15), adjust(noYellow, 1.05, 0.95, 0.85)
        };
        for (int i = 0; i < names.length; i++) {
            PigDetector.DetectionResult r = run(tests[i], d, c);
            System.out.printf("  %-18s: fish=%d, pigs=%d (%dms)%n",
                    names[i], count(r, PigDetector.TargetType.FISH), count(r, PigDetector.TargetType.PIG), r.elapsedMs);
        }

        BufferedImage decoy = makeDecoyWithOverlays();
        PigDetector.DetectionResult dr = run(decoy, d, c);
        System.out.printf("\nDecoy+Overlay test (expect 0/0): pigs=%d, fish=%d%n",
                count(dr, PigDetector.TargetType.PIG), count(dr, PigDetector.TargetType.FISH));

        // Combined scene: 13 pigs + 2 fish
        BufferedImage combined = makeCombined(pigImg, fishImg);
        PigDetector.DetectionResult cr = run(combined, d, c);
        System.out.printf("Combined scene (expect 13/2): pigs=%d, fish=%d (%dms)%n",
                count(cr, PigDetector.TargetType.PIG), count(cr, PigDetector.TargetType.FISH), cr.elapsedMs);

        // Save annotated images
        ImageIO.write(annotate(fishImg, run(fishImg, d, c)), "png", new File(args[2]));
        ImageIO.write(annotate(combined, cr), "png", new File(args[3]));
    }
}
