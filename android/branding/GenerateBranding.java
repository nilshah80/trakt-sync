import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.imageio.ImageIO;

/** Deterministic native assets for the approved Option A / Sync Play design. */
public final class GenerateBranding {
    static final String NAVY = "#152B3C", MINT = "#71E3BB", WHITE = "#FCFAF7";
    static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    static final Shape TOP = top(), PLAY = play();

    static Shape top() {
        Path2D.Double p = new Path2D.Double();
        p.moveTo(14, 44);
        p.curveTo(18, 24, 34, 12, 52, 12);
        p.curveTo(64, 12, 75, 16, 82, 23);
        p.lineTo(88, 17);
        p.quadTo(89.5, 15.5, 90, 18);
        p.lineTo(94, 39.5);
        p.quadTo(94.5, 42, 92, 41.5);
        p.lineTo(71, 37);
        p.quadTo(69.5, 36.7, 71, 35.2);
        p.lineTo(75.5, 30.8);
        p.curveTo(69, 26, 61, 23, 52, 23);
        p.curveTo(40, 23, 29, 31, 25.5, 46);
        p.quadTo(25.3, 47, 24, 46.8);
        p.lineTo(15, 45.5);
        p.quadTo(13.7, 45.3, 14, 44);
        p.closePath();
        return p;
    }

    static Shape play() {
        Path2D.Double p = new Path2D.Double();
        p.moveTo(44.5, 34.5);
        p.quadTo(41, 32.5, 41, 36.5);
        p.lineTo(41, 64);
        p.quadTo(41, 68, 44.5, 66);
        p.lineTo(66.5, 53);
        p.quadTo(70, 50.7, 66.5, 48.5);
        p.closePath();
        return p;
    }

    static String path(Shape shape) {
        StringBuilder out = new StringBuilder();
        double[] a = new double[6];
        PathIterator it = shape.getPathIterator(null);
        while (!it.isDone()) {
            int type = it.currentSegment(a),
                    n =
                            type == PathIterator.SEG_MOVETO || type == PathIterator.SEG_LINETO
                                    ? 2
                                    : type == PathIterator.SEG_QUADTO
                                            ? 4
                                            : type == PathIterator.SEG_CUBICTO ? 6 : 0;
            out.append(type == 0 ? 'M' : type == 1 ? 'L' : type == 2 ? 'Q' : type == 3 ? 'C' : 'Z');
            for (int i = 0; i < n; i++) {
                if (i > 0) out.append(',');
                out.append(
                        String.format(Locale.ROOT, "%.3f", a[i])
                                .replaceAll("0+$", "")
                                .replaceAll("\\.$", ""));
            }
            it.next();
        }
        return out.toString();
    }

    static String vectorPath(String color, Shape shape) {
        return "<path android:fillColor=\""
                + color
                + "\" android:pathData=\""
                + path(shape)
                + "\"/>";
    }

    static String svgPath(String color, Shape shape) {
        return "<path fill=\"" + color + "\" d=\"" + path(shape) + "\"/>";
    }

    static String mark(boolean android) {
        return (android ? vectorPath(MINT, TOP) : svgPath(MINT, TOP))
                + (android
                        ? "<group android:rotation=\"180\" android:pivotX=\"50\" android:pivotY=\"50\">"
                        : "<g transform=\"rotate(180 50 50)\">")
                + (android ? vectorPath(MINT, TOP) : svgPath(MINT, TOP))
                + (android ? "</group>" : "</g>")
                + (android ? vectorPath(WHITE, PLAY) : svgPath(WHITE, PLAY));
    }

    static void write(Path file, String value) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, value + "\n");
    }

    static void mark(Graphics2D original, double x, double y, double scale) {
        Graphics2D g = (Graphics2D) original.create();
        g.translate(x, y);
        g.scale(scale, scale);
        g.setColor(Color.decode(MINT));
        g.fill(TOP);
        g.rotate(Math.PI, 50, 50);
        g.fill(TOP);
        g.rotate(-Math.PI, 50, 50);
        g.setColor(Color.decode(WHITE));
        g.fill(PLAY);
        g.dispose();
    }

    static Shape text(Font font, String value, float size, double x, double y) {
        return font.deriveFont(size).createGlyphVector(FRC, value).getOutline((float) x, (float) y);
    }

    static BufferedImage image(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    static Graphics2D graphics(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path root = Path.of("").toAbsolutePath();
        if (!Files.isRegularFile(root.resolve("android/app/src/main/AndroidManifest.xml")))
            throw new IllegalStateException("Run from the project root");
        Path fontPath =
                args.length > 0
                        ? Path.of(args[0])
                        : Path.of("/System/Library/Fonts/Supplemental/Arial Bold.ttf");
        Font font =
                Files.exists(fontPath)
                        ? Font.createFont(Font.TRUETYPE_FONT, fontPath.toFile())
                        : new Font(Font.SANS_SERIF, Font.BOLD, 30);
        Shape title = text(font, "Shield", 25, 130, 78),
                name = text(font, "Watch Sync", 30, 130, 116);
        if (name.getBounds2D().getMaxX() > 302)
            throw new IllegalStateException("Banner lettering exceeds its safe margin");
        Path res = root.resolve("android/app/src/main/res"),
                source = root.resolve("android/branding"),
                preview = root.resolve("captures/branding");
        Files.createDirectories(preview);
        String header =
                "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"100\" android:viewportHeight=\"100\">";
        Shape background = new RoundRectangle2D.Double(0, 0, 100, 100, 34, 34);
        write(
                res.resolve("mipmap-anydpi/watchsync_launcher.xml"),
                header
                        + vectorPath(NAVY, background)
                        + "<group android:scaleX=\"0.8\" android:scaleY=\"0.8\" android:translateX=\"10\" android:translateY=\"10\">"
                        + mark(true)
                        + "</group></vector>");
        write(
                res.resolve("drawable/watchsync_foreground.xml"),
                "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"108\" android:viewportHeight=\"108\"><group android:scaleX=\"0.65\" android:scaleY=\"0.65\" android:translateX=\"21.5\" android:translateY=\"21.5\">"
                        + mark(true)
                        + "</group></vector>");
        write(
                res.resolve("drawable/watchsync_background.xml"),
                "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" android:shape=\"rectangle\"><solid android:color=\""
                        + NAVY
                        + "\"/></shape>");
        write(
                res.resolve("mipmap-anydpi-v26/watchsync_launcher.xml"),
                "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\"><background android:drawable=\"@drawable/watchsync_background\"/><foreground android:drawable=\"@drawable/watchsync_foreground\"/></adaptive-icon>");
        write(
                source.resolve("watchsync-icon.svg"),
                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 100\">"
                        + svgPath(NAVY, background)
                        + "<g transform=\"translate(10 10) scale(.8)\">"
                        + mark(false)
                        + "</g></svg>");
        write(
                source.resolve("watchsync-banner.svg"),
                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 320 180\"><rect width=\"320\" height=\"180\" fill=\""
                        + NAVY
                        + "\"/><g transform=\"translate(18 38) scale(1.04)\">"
                        + mark(false)
                        + "</g>"
                        + svgPath(WHITE, title)
                        + svgPath(WHITE, name)
                        + "</svg>");
        BufferedImage icon = image(512, 512);
        Graphics2D gi = graphics(icon);
        gi.scale(5.12, 5.12);
        gi.setColor(Color.decode(NAVY));
        gi.fill(background);
        mark(gi, 10, 10, .8);
        gi.dispose();
        ImageIO.write(icon, "png", preview.resolve("app-icon.png").toFile());
        for (int scale : new int[] {1, 4}) {
            BufferedImage banner = image(320 * scale, 180 * scale);
            Graphics2D g = graphics(banner);
            g.scale(scale, scale);
            g.setColor(Color.decode(NAVY));
            g.fillRect(0, 0, 320, 180);
            mark(g, 18, 38, 1.04);
            g.setColor(Color.decode(WHITE));
            g.fill(title);
            g.fill(name);
            g.dispose();
            Path output =
                    scale == 1
                            ? res.resolve("mipmap-xhdpi/watchsync_banner.png")
                            : preview.resolve("tv-banner.png");
            Files.createDirectories(output.getParent());
            ImageIO.write(banner, "png", output.toFile());
        }
        System.out.println(
                "Generated approved Sync Play assets; banner 320x180; font " + font.getFontName());
    }
}
