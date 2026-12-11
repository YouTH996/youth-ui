package cn.youth996.uisite.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 聊天文件下载：统一以附件形式返回，避免上传的 HTML/SVG 等在同源内联执行。
 */
@RestController
@RequestMapping("/api/chat/files")
public class ChatFileController {

    private final Path fileDir;

    public ChatFileController(@Value("${site.chat.file-upload-dir:./data/uploads/files}") String fileDir) {
        this.fileDir = Paths.get(fileDir).toAbsolutePath().normalize();
    }

    @GetMapping("/{filename}")
    public ResponseEntity<Resource> download(@PathVariable String filename,
                                             @RequestParam(required = false) String name) throws IOException {
        if (filename == null || !filename.matches("[A-Za-z0-9._-]{1,80}")) {
            return ResponseEntity.notFound().build();
        }
        Path path = fileDir.resolve(filename).normalize();
        if (!path.startsWith(fileDir) || !Files.isRegularFile(path)) {
            return ResponseEntity.notFound().build();
        }
        String displayName = sanitize(name == null || name.isBlank() ? filename : name);
        String encoded = URLEncoder.encode(displayName, StandardCharsets.UTF_8).replace("+", "%20");
        String ascii = displayName.replaceAll("[^A-Za-z0-9._-]", "_");
        String disposition = "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(Files.size(path))
                .body(new FileSystemResource(path));
    }

    private static String sanitize(String raw) {
        String value = raw.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        value = value.replaceAll("[\\r\\n\\t\\u0000\"]", "").strip();
        if (value.isEmpty()) {
            value = "file";
        }
        return value.length() > 120 ? value.substring(0, 120) : value;
    }
}
