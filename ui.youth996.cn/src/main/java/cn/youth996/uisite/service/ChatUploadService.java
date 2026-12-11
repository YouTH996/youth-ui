package cn.youth996.uisite.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 聊天图片上传：校验格式与大小，服务端统一压缩、缩放到合适尺寸，并移除 EXIF 等元数据。
 */
@Service
public class ChatUploadService {

    private static final Logger log = LoggerFactory.getLogger(ChatUploadService.class);

    private static final long MAX_SIZE = 20L * 1024 * 1024;
    private static final long MAX_FILE_SIZE = 100L * 1024 * 1024;
    private static final long MAX_PIXELS = 60_000_000L;
    private static final Set<String> SUPPORTED_FORMATS = Set.of("JPEG", "JPG", "PNG", "GIF", "WEBP");

    private final Path uploadDir;
    private final Path fileDir;
    private final int maxDimension;
    private final float quality;

    public ChatUploadService(@Value("${site.chat.upload-dir:./data/uploads/chat}") String uploadDir,
                             @Value("${site.chat.file-upload-dir:./data/uploads/files}") String fileDir,
                             @Value("${site.chat.image.max-dimension:1920}") int maxDimension,
                             @Value("${site.chat.image.quality:0.82}") float quality) {
        this.uploadDir = Paths.get(uploadDir).toAbsolutePath().normalize();
        this.fileDir = Paths.get(fileDir).toAbsolutePath().normalize();
        this.maxDimension = Math.max(320, maxDimension);
        this.quality = Math.min(0.95f, Math.max(0.5f, quality));
        try {
            Files.createDirectories(this.uploadDir);
            Files.createDirectories(this.fileDir);
        } catch (IOException ex) {
            throw new IllegalStateException("无法创建上传目录", ex);
        }
    }

    @PostConstruct
    void initImageIo() {
        // Spring Boot 嵌套 jar 下的 ImageIO 插件需要通过线程上下文类加载器重新扫描
        ImageIO.setUseCache(false);
        ImageIO.scanForPlugins();
    }

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要发送的图片");
        }
        if (file.getSize() > MAX_SIZE) {
            throw new IllegalArgumentException("图片大小不能超过 20MB");
        }

        byte[] original;
        try {
            original = file.getBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("图片读取失败，请稍后重试", ex);
        }

        String format = detectFormat(original);
        if (format == null || !SUPPORTED_FORMATS.contains(format)) {
            throw new IllegalArgumentException("仅支持 JPG、PNG、GIF、WebP 格式的图片");
        }

        // GIF 保留动图，不做压缩
        if ("GIF".equals(format)) {
            String url = save(original, "gif");
            log.info("chat gif {}KB kept as-is", original.length / 1024);
            return url;
        }

        try {
            BufferedImage image = readImage(original);
            int orientation = readOrientation(original);
            if (orientation != 1) {
                image = orient(image, orientation);
            }
            boolean keepAlpha = image.getColorModel().hasAlpha();
            boolean keepPng = keepAlpha || "PNG".equals(format);
            int sourceWidth = image.getWidth();
            int sourceHeight = image.getHeight();
            image = resize(image, keepAlpha);

            byte[] encoded = keepPng ? encodePng(image) : encodeJpeg(image);
            String extension = keepPng ? "png" : "jpg";
            String url = save(encoded, extension);
            log.info("chat image {}x{} {}KB -> {}x{} {}KB ({})", sourceWidth, sourceHeight,
                    original.length / 1024, image.getWidth(), image.getHeight(), encoded.length / 1024, extension);
            return url;
        } catch (IOException ex) {
            throw new IllegalArgumentException("图片解析失败，请换一张 JPG 或 PNG 图片", ex);
        } catch (RuntimeException ex) {
            if (ex instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException("图片处理失败，请换一张图片重试", ex);
        }
    }

    /**
     * 普通文件上传：不压缩，只校验大小并生成不可猜测的存储名。
     */
    public String storeFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要发送的文件");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("文件大小不能超过 100MB");
        }
        String originalName = sanitizeFilename(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        String storedName = UUID.randomUUID().toString().replace("-", "")
                + (extension.isEmpty() ? "" : "." + extension);
        Path target = fileDir.resolve(storedName).normalize();
        if (!target.startsWith(fileDir)) {
            throw new IllegalArgumentException("文件名不合法");
        }
        try (InputStream input = file.getInputStream()) {
            Files.copy(input, target);
        } catch (IOException ex) {
            throw new IllegalStateException("文件保存失败，请稍后重试", ex);
        }
        log.info("chat file {}KB stored as {}", file.getSize() / 1024, storedName);
        return "/api/chat/files/" + storedName;
    }

    private static String sanitizeFilename(String raw) {
        String name = raw == null ? "" : raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\r\\n\\t\\u0000]", "").strip();
        if (name.isEmpty()) {
            name = "file";
        }
        return name.length() > 120 ? name.substring(0, 120) : name;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return extension.matches("[a-z0-9]{1,10}") ? extension : "";
    }

    private String detectFormat(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                return reader.getFormatName().toUpperCase(Locale.ROOT);
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            return null;
        }
    }

    private BufferedImage readImage(byte[] bytes) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                throw new IllegalArgumentException("图片读取失败，请重试");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("无法识别图片格式");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    throw new IllegalArgumentException("图片分辨率过高，请压缩后再上传");
                }
                int longest = Math.max(width, height);
                int subsampling = Math.max(1, longest / Math.max(1, maxDimension * 2));
                ImageReadParam param = reader.getDefaultReadParam();
                if (subsampling > 1) {
                    param.setSourceSubsampling(subsampling, subsampling, 0, 0);
                }
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    private int readOrientation(byte[] bytes) {
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
            ExifIFD0Directory directory = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
            if (directory == null || !directory.containsTag(ExifIFD0Directory.TAG_ORIENTATION)) {
                return 1;
            }
            return directory.getInt(ExifIFD0Directory.TAG_ORIENTATION);
        } catch (Exception ex) {
            return 1;
        }
    }

    private BufferedImage orient(BufferedImage source, int orientation) {
        int width = source.getWidth();
        int height = source.getHeight();
        int targetType = source.getType() == BufferedImage.TYPE_CUSTOM
                ? BufferedImage.TYPE_INT_ARGB : source.getType();
        BufferedImage target = new BufferedImage(
                orientation >= 5 ? height : width,
                orientation >= 5 ? width : height,
                targetType);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int nx;
                int ny;
                switch (orientation) {
                    case 2 -> { nx = width - 1 - x; ny = y; }
                    case 3 -> { nx = width - 1 - x; ny = height - 1 - y; }
                    case 4 -> { nx = x; ny = height - 1 - y; }
                    case 5 -> { nx = y; ny = x; }
                    case 6 -> { nx = height - 1 - y; ny = x; }
                    case 7 -> { nx = height - 1 - y; ny = width - 1 - x; }
                    case 8 -> { nx = y; ny = width - 1 - x; }
                    default -> { nx = x; ny = y; }
                }
                target.setRGB(nx, ny, source.getRGB(x, y));
            }
        }
        return target;
    }

    private BufferedImage resize(BufferedImage source, boolean alpha) {
        int width = source.getWidth();
        int height = source.getHeight();
        int longest = Math.max(width, height);
        if (longest <= maxDimension && alpha) {
            return source;
        }
        double ratio = Math.min(1.0, maxDimension / (double) longest);
        int targetWidth = Math.max(1, (int) Math.round(width * ratio));
        int targetHeight = Math.max(1, (int) Math.round(height * ratio));
        BufferedImage target = new BufferedImage(targetWidth, targetHeight,
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            if (!alpha) {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, targetWidth, targetHeight);
            }
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private byte[] encodeJpeg(BufferedImage image) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IllegalStateException("缺少 JPEG 编码器");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(output)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    private byte[] encodePng(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) {
            throw new IllegalStateException("缺少 PNG 编码器");
        }
        return output.toByteArray();
    }

    private String save(byte[] content, String extension) {
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path target = uploadDir.resolve(filename).normalize();
        if (!target.startsWith(uploadDir)) {
            throw new IllegalArgumentException("文件名不合法");
        }
        try {
            Files.write(target, content);
        } catch (IOException ex) {
            throw new IllegalStateException("图片保存失败，请稍后重试", ex);
        }
        return "/uploads/chat/" + filename;
    }
}
