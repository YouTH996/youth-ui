package cn.youth996.uisite.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AdminAuthInterceptor adminAuthInterceptor;
    private final Path chatUploadDir;

    public WebConfig(AdminAuthInterceptor adminAuthInterceptor,
                     @Value("${site.chat.upload-dir:./data/uploads/chat}") String chatUploadDir) {
        this.adminAuthInterceptor = adminAuthInterceptor;
        this.chatUploadDir = Paths.get(chatUploadDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.chatUploadDir);
        } catch (IOException ignored) {
            // 上传目录创建失败时由上传接口返回具体错误
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/api/admin/**")
                .excludePathPatterns("/api/admin/login");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/admin").setViewName("forward:/admin.html");
        registry.addViewController("/chat").setViewName("forward:/chat.html");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/chat/**")
                .addResourceLocations(chatUploadDir.toUri().toString())
                .setCacheControl(CacheControl.maxAge(7, TimeUnit.DAYS));
    }
}
