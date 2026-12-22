import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Genera le icone dell'app dal logo "LS dinamico".
 *
 * Uso (dalla radice del progetto, JDK 17+):
 *   java tools/icons/GenerateIcons.java Documentation/logo/Lieve-Studio-logo.png desktopApp/icons
 *   iconutil -c icns desktopApp/icons/LieveStudio.iconset -o desktopApp/icons/LieveStudio.icns   (solo macOS)
 *
 * Produce: LieveStudio.png (1024), LieveStudio.ico (16–256, PNG incorporati), LieveStudio.iconset/.
 */
public class GenerateIcons {
    public static void main(String[] args) throws Exception {
        File source = new File(args[0]);
        File outDir = new File(args[1]);
        outDir.mkdirs();
        BufferedImage logo = trim(ImageIO.read(source));
        BufferedImage master = compose(logo, 1024);
        ImageIO.write(master, "png", new File(outDir, "LieveStudio.png"));

        File iconset = new File(outDir, "LieveStudio.iconset");
        iconset.mkdirs();
        int[] sizes = {16, 32, 128, 256, 512};
        for (int s : sizes) {
            ImageIO.write(compose(logo, s), "png", new File(iconset, "icon_" + s + "x" + s + ".png"));
            ImageIO.write(compose(logo, s * 2), "png", new File(iconset, "icon_" + s + "x" + s + "@2x.png"));
        }
        writeIco(new File(outDir, "LieveStudio.ico"), logo, new int[]{16, 24, 32, 48, 64, 128, 256});
    }

    /** Ritaglia il margine bianco attorno al tracciato blu. */
    static BufferedImage trim(BufferedImage img) {
        int minX = img.getWidth(), minY = img.getHeight(), maxX = 0, maxY = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int a = (rgb >>> 24) & 0xFF;
                if (a > 128 && b > 150 && r < 120 && g < 170) {
                    minX = Math.min(minX, x); minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
                }
            }
        }
        BufferedImage out = new BufferedImage(maxX - minX + 1, maxY - minY + 1, BufferedImage.TYPE_INT_ARGB);
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                // Il bianco diventa trasparente, il blu resta pieno (con bordo morbido).
                int srcAlpha = (rgb >>> 24) & 0xFF;
                int whiteness = Math.min(r, g);
                int alpha = Math.min(srcAlpha, Math.max(0, Math.min(255, (255 - whiteness) * 255 / 200)));
                out.setRGB(x - minX, y - minY, (alpha << 24) | 0x006BFA);
            }
        }
        return out;
    }

    /** Quadrato arrotondato chiaro con il logo blu centrato, margini in stile macOS. */
    static BufferedImage compose(BufferedImage logo, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        double margin = size * 0.09;
        double tile = size - 2 * margin;
        RoundRectangle2D shape = new RoundRectangle2D.Double(margin, margin, tile, tile, tile * 0.45, tile * 0.45);
        g.setPaint(new GradientPaint(0, (float) margin, new Color(0xFFFFFF), 0, (float) (margin + tile), new Color(0xE9F1FF)));
        g.fill(shape);
        g.setColor(new Color(0, 0, 0, 28));
        g.draw(shape);
        double inner = tile * 0.72;
        double scale = Math.min(inner / logo.getWidth(), inner / logo.getHeight());
        int w = (int) Math.round(logo.getWidth() * scale);
        int h = (int) Math.round(logo.getHeight() * scale);
        g.setComposite(AlphaComposite.SrcOver);
        g.drawImage(logo, (size - w) / 2, (size - h) / 2 + (int) (size * 0.01), w, h, null);
        g.dispose();
        return out;
    }

    /** ICO con immagini PNG incorporate (supportato da Windows Vista in poi). */
    static void writeIco(File file, BufferedImage logo, int[] sizes) throws Exception {
        List<byte[]> images = new ArrayList<>();
        for (int s : sizes) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(compose(logo, s), "png", bytes);
            images.add(bytes.toByteArray());
        }
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
            writeShortLE(out, 0); writeShortLE(out, 1); writeShortLE(out, sizes.length);
            int offset = 6 + 16 * sizes.length;
            for (int i = 0; i < sizes.length; i++) {
                int s = sizes[i];
                out.writeByte(s >= 256 ? 0 : s); out.writeByte(s >= 256 ? 0 : s);
                out.writeByte(0); out.writeByte(0);
                writeShortLE(out, 1); writeShortLE(out, 32);
                writeIntLE(out, images.get(i).length); writeIntLE(out, offset);
                offset += images.get(i).length;
            }
            for (byte[] img : images) out.write(img);
        }
    }

    static void writeShortLE(DataOutputStream o, int v) throws Exception { o.writeByte(v & 0xFF); o.writeByte((v >> 8) & 0xFF); }
    static void writeIntLE(DataOutputStream o, int v) throws Exception { writeShortLE(o, v & 0xFFFF); writeShortLE(o, (v >> 16) & 0xFFFF); }
}
