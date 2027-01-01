import com.pigautoclicker.app.PigDetector;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class VerifyRoi {
    static void check(String name, BufferedImage img, PigDetector d, int l, int t, int r, int b, String savePath) throws Exception {
        int w = img.getWidth(), h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        PigDetector.Config cfg = new PigDetector.Config();
        cfg.hasRoiRect = true;
        cfg.roiLeft = l; cfg.roiTop = t; cfg.roiRight = r; cfg.roiBottom = b;
        PigDetector.DetectionResult res = d.detect(argb, w, h, cfg);
        int pigs = 0, fish = 0, outside = 0;
        for (PigDetector.PigMatch m : res.matches) {
            if (m.type == PigDetector.TargetType.FISH) fish++;
            else pigs++;
            if (m.x < l || m.x > r || m.y < t || m.y > b) {
                outside++;
            }
        }
        System.out.printf("ROI %-22s [%d,%d-%d,%d]: pigs=%d fish=%d outside=%d (%dms)%n",
                name, l, t, r, b, pigs, fish, outside, res.elapsedMs);
        if (outside > 0) {
            throw new IllegalStateException("Detection leaked outside ROI!");
        }
        if (savePath != null) {
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.drawImage(img, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(0, 0, 0, 140));
            g.fillRect(0, 0, w, t);
            g.fillRect(0, b, w, h - b);
            g.fillRect(0, t, l, b - t);
            g.fillRect(r, t, w - r, b - t);
            g.setColor(Color.WHITE);
            float[] dash = {12f, 8f};
            g.setStroke(new BasicStroke(3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, dash, 0f));
            g.drawRect(l, t, r - l, b - t);
            g.setColor(new Color(0, 230, 118));
            g.setStroke(new BasicStroke(5f));
            int arm = 30;
            g.drawLine(l, t, l+arm, t); g.drawLine(l, t, l, t+arm);
            g.drawLine(r, t, r-arm, t); g.drawLine(r, t, r, t+arm);
            g.drawLine(l, b, l+arm, b); g.drawLine(l, b, l, b-arm);
            g.drawLine(r, b, r-arm, b); g.drawLine(r, b, r, b-arm);
            g.setFont(new Font("SansSerif", Font.BOLD, 18));
            int i = 1;
            for (PigDetector.PigMatch m : res.matches) {
                boolean isFish = m.type == PigDetector.TargetType.FISH;
                Color c = isFish ? new Color(255, 230, 0) : new Color(0, 230, 118);
                g.setColor(c);
                g.setStroke(new BasicStroke(4f));
                float rad = m.bodyRadius;
                g.drawOval(Math.round(m.x-rad), Math.round(m.y-rad), Math.round(rad*2), Math.round(rad*2));
                g.fillOval(Math.round(m.x-5), Math.round(m.y-5), 10, 10);
                g.setColor(new Color(0, 0, 0, 190));
                String lbl = String.format("#%d %s", i++, isFish ? "F" : "P");
                g.fillRoundRect(Math.round(m.x-26), Math.round(m.y-rad-24), 52, 22, 6, 6);
                g.setColor(c);
                g.drawString(lbl, Math.round(m.x-19), Math.round(m.y-rad-7));
            }
            g.dispose();
            ImageIO.write(out, "png", new File(savePath));
        }
    }

    public static void main(String[] args) throws Exception {
        BufferedImage pigImg = ImageIO.read(new File(args[0]));
        BufferedImage fishImg = ImageIO.read(new File(args[1]));
        // Build combined scene (13 pigs + 2 fish) directly
        BufferedImage combined = VerifyBoth.makeCombined(pigImg, fishImg);
        PigDetector d = new PigDetector();
        check("Center crop", combined, d, 200, 310, 740, 790, args[2]);
        check("Top half", combined, d, 0, 0, 950, 420, null);
        check("Empty wood strip", combined, d, 200, 0, 560, 150, null);
        check("Upper fish only", combined, d, 210, 350, 445, 535, null);
        check("Full image ROI", combined, d, 0, 0, 950, 1024, null);
        System.out.println("ALL ROI CHECKS PASSED!");
    }
}
