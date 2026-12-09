import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/** Converts an emulator capture using the JDK already installed by Android CI. */
class MarketplaceScreenshot {
    private static void checkDimensions(BufferedImage image, Path path) throws IOException {
        if (image == null || image.getWidth() != 1080 || image.getHeight() != 1920) {
            throw new IOException("Expected a 1080 x 1920 screenshot: " + path);
        }
    }

    public static void main(String[] args) throws IOException {
        Path source = Path.of(args[0]);
        Path target = Path.of(args[1]);
        BufferedImage capture = ImageIO.read(source.toFile());
        checkDimensions(capture, source);
        BufferedImage rgb = new BufferedImage(1080, 1920, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.drawImage(capture, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(target.toFile())) {
            writer.setOutput(output);
            ImageWriteParam options = writer.getDefaultWriteParam();
            options.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            options.setCompressionQuality(0.92f);
            writer.write(null, new IIOImage(rgb, null, null), options);
        } finally {
            writer.dispose();
        }
        checkDimensions(ImageIO.read(target.toFile()), target);
        if (Files.size(target) >= 1_000_000) {
            throw new IOException("Marketplace JPEG exceeds size limit: " + target);
        }
    }
}
