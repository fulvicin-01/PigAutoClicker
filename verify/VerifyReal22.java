import com.pigautoclicker.app.PigDetector;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class VerifyReal22 {
    public static void main(String[] args) throws Exception {
        BufferedImage img = ImageIO.read(new File(args[0]));
        int w = img.getWidth(), h = img.getHeight();
        System.out.printf("Image size: %dx%d%n", w, h);
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);

        // Tabletop ROI (excluding top HUD and bottom buttons)
        int l = Math.round(w * 0.00f);
        int t = Math.round(h * 0.25f);
        int r = Math.round(w * 1.00f);
        int b = Math.round(h * 0.80f);

        PigDetector d = new PigDetector();
        PigDetector.Config c = new PigDetector.Config();
        c.hasRoiRect = true; c.roiLeft = l; c.roiTop = t; c.roiRight = r; c.roiBottom = b;
        c.detectPigs = true; c.detectFish = true; c.detectPigShapesInRoi = true;
        c.sensitivity = PigDetector.Sensitivity.BALANCED;

        PigDetector.DetectionResult res = d.detect(argb, w, h, c);
        int pigs = 0, fish = 0, shapes = 0;
        for (PigDetector.PigMatch m : res.matches) {
            if (m.type == PigDetector.TargetType.PIG) pigs++;
            else if (m.type == PigDetector.TargetType.FISH) fish++;
            else shapes++;
        }
        System.out.printf("REAL 22-PIG SCREENSHOT [BALANCED]: PIG=%d FISH=%d SHAPE=%d TOTAL=%d (%dms)%n",
                pigs, fish, shapes, res.matches.size(), res.elapsedMs);

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0, 0, 0, 120));
        g.fillRect(0, 0, w, t);
        g.fillRect(0, b, w, h - b);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{8f, 6f}, 0f));
        g.drawRect(l, t, r - l - 1, b - t);

        g.setFont(new Font("SansSerif", Font.BOLD, 12));
        int idx = 1;
        for (PigDetector.PigMatch m : res.matches) {
            Color col = m.type == PigDetector.TargetType.PIG ? new Color(0, 230, 118)
                    : (m.type == PigDetector.TargetType.FISH ? new Color(255, 230, 0) : new Color(118, 255, 3));
            g.setColor(col);
            g.setStroke(m.type == PigDetector.TargetType.PIG_SHAPE
                    ? new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[]{7f, 5f}, 0f)
                    : new BasicStroke(2.5f));
            float rad = m.bodyRadius;
            g.drawOval(Math.round(m.x - rad), Math.round(m.y - rad), Math.round(rad * 2), Math.round(rad * 2));
            g.fillOval(Math.round(m.x - 3), Math.round(m.y - 3), 6, 6);
            String tag = String.format("%d%s", idx++, m.type == PigDetector.TargetType.PIG ? "P" : (m.type == PigDetector.TargetType.FISH ? "F" : "S"));
            g.setColor(new Color(0, 0, 0, 195));
            g.fillRoundRect(Math.round(m.x - 16), Math.round(m.y - rad - 16), 32, 15, 4, 4);
            g.setColor(col);
            g.drawString(tag, Math.round(m.x - 11), Math.round(m.y - rad - 4));
        }
        g.dispose();
        ImageIO.write(out, "png", new File(args[1]));
    }
}
