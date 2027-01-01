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

public class VerifyDetector {
    static PigDetector.DetectionResult runOn(BufferedImage img, PigDetector detector, PigDetector.Config cfg) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        return detector.detect(argb, w, h, cfg);
    }

    static BufferedImage scale(BufferedImage src, double f) {
        int nw = (int) Math.round(src.getWidth() * f);
        int nh = (int) Math.round(src.getHeight() * f);
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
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

    static BufferedImage makeDecoy() {
        BufferedImage img = new BufferedImage(950, 1024, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(60, 38, 22));
        g.fillRect(0, 0, 950, 1024);
        // Pink UI button with dark bar (no eyes)
        g.setColor(new Color(232, 160, 145));
        g.fillRoundRect(100, 100, 260, 120, 40, 40);
        g.setColor(new Color(45, 10, 22));
        g.fillRect(190, 152, 80, 14);
        // Pink card with dark vertical bar inside white top & bottom
        g.setColor(new Color(245, 240, 235));
        g.fillRect(450, 80, 300, 320);
        g.setColor(new Color(232, 160, 145));
        g.fillOval(520, 130, 160, 220);
        g.setColor(new Color(45, 10, 22));
        g.fillRect(594, 210, 12, 56);
        // Dark brown wood shadow bars
        g.setColor(new Color(30, 12, 8));
        g.fillRect(100, 500, 12, 80);
        g.fillRect(300, 500, 90, 10);
        g.dispose();
        return img;
    }

    public static void main(String[] args) throws Exception {
        BufferedImage img = ImageIO.read(new File(args[0]));
        PigDetector detector = new PigDetector();

        for (PigDetector.Sensitivity sens : PigDetector.Sensitivity.values()) {
            PigDetector.Config cfg = new PigDetector.Config();
            cfg.sensitivity = sens;
            PigDetector.DetectionResult r = runOn(img, detector, cfg);
            System.out.printf("Original [%s]: %d pigs, %d ms (work %dx%d)%n",
                    sens, r.matches.size(), r.elapsedMs, r.workWidth, r.workHeight);
        }

        PigDetector.Config cfg = new PigDetector.Config();
        cfg.sensitivity = PigDetector.Sensitivity.BALANCED;
        PigDetector.DetectionResult res = runOn(img, detector, cfg);

        // Save annotated visualization
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif", Font.BOLD, 20));
        int idx = 1;
        for (PigDetector.PigMatch m : res.matches) {
            float rad = m.bodyRadius;
            g.setColor(new Color(0, 230, 118));
            g.setStroke(new BasicStroke(4f));
            g.drawOval(Math.round(m.x - rad), Math.round(m.y - rad), Math.round(rad * 2), Math.round(rad * 2));
            // Head direction arrow
            float ax = m.x + (float) Math.cos(m.headAngleRad) * (rad * 0.95f);
            float ay = m.y + (float) Math.sin(m.headAngleRad) * (rad * 0.95f);
            g.setColor(new Color(0, 229, 255));
            g.setStroke(new BasicStroke(4f));
            g.drawLine(Math.round(m.x), Math.round(m.y), Math.round(ax), Math.round(ay));
            g.fillOval(Math.round(ax - 6), Math.round(ay - 6), 12, 12);
            // Center crosshair
            g.setColor(Color.YELLOW);
            g.fillOval(Math.round(m.x - 5), Math.round(m.y - 5), 10, 10);
            // Label
            String label = String.format("#%d %.0f%%", idx++, m.confidence * 100f);
            g.setColor(new Color(0, 0, 0, 180));
            g.fillRoundRect(Math.round(m.x - 36), Math.round(m.y - rad - 26), 86, 24, 6, 6);
            g.setColor(new Color(0, 230, 118));
            g.drawString(label, Math.round(m.x - 31), Math.round(m.y - rad - 7));
        }
        g.dispose();
        ImageIO.write(out, "png", new File(args[1]));

        // Stress tests
        System.out.println("\n--- Stress Tests (BALANCED) ---");
        System.out.printf("Scale 0.5x: %d pigs (%d ms)%n", runOn(scale(img, 0.5), detector, cfg).matches.size(), runOn(scale(img, 0.5), detector, cfg).elapsedMs);
        System.out.printf("Scale 0.7x: %d pigs (%d ms)%n", runOn(scale(img, 0.7), detector, cfg).matches.size(), runOn(scale(img, 0.7), detector, cfg).elapsedMs);
        System.out.printf("Scale 1.5x: %d pigs (%d ms)%n", runOn(scale(img, 1.5), detector, cfg).matches.size(), runOn(scale(img, 1.5), detector, cfg).elapsedMs);
        System.out.printf("Rotate 37°: %d pigs%n", runOn(rotate(img, 37), detector, cfg).matches.size());
        System.out.printf("Rotate 90°: %d pigs%n", runOn(rotate(img, 90), detector, cfg).matches.size());
        System.out.printf("Rotate 180°: %d pigs%n", runOn(rotate(img, 180), detector, cfg).matches.size());
        System.out.printf("Darker 0.8x: %d pigs%n", runOn(adjust(img, 0.8, 0.8, 0.8), detector, cfg).matches.size());
        System.out.printf("Brighter 1.15x: %d pigs%n", runOn(adjust(img, 1.15, 1.15, 1.15), detector, cfg).matches.size());
        System.out.printf("Warm tint: %d pigs%n", runOn(adjust(img, 1.05, 0.95, 0.85), detector, cfg).matches.size());
        System.out.printf("Decoy UI (expect 0): %d pigs%n", runOn(makeDecoy(), detector, cfg).matches.size());
    }
}
