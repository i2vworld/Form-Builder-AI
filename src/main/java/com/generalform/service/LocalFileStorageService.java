package com.generalform.service;

import com.generalform.dto.SasUrlResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "file.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalFileStorageService implements FileStorageService {

    private static final String URL_PREFIX = "/uploads/";

    @Value("${file.storage.local.dir:./uploads}")
    private String storageDir;

    @Override
    public SasUrlResponse uploadFile(MultipartFile file) throws IOException {
        return uploadFile(file, null);
    }

    @Override
    public SasUrlResponse uploadFile(MultipartFile file, String folderName) throws IOException {
        return uploadFile(file, null, folderName);
    }

    @Override
    public SasUrlResponse uploadFile(MultipartFile file, String containerName, String folderName) throws IOException {
        String safeName = sanitize(file.getOriginalFilename());
        Path rootDir = Paths.get(storageDir).toAbsolutePath().normalize();
        if (containerName != null && !containerName.isBlank()) {
            rootDir = rootDir.resolve(sanitize(containerName));
        }
        Path targetDir;
        String urlPath;
        String safeFolder = null;
        if (folderName != null && !folderName.isBlank()) {
            safeFolder = sanitize(folderName);
            targetDir = rootDir.resolve(safeFolder);
            urlPath = URL_PREFIX + (containerName != null && !containerName.isBlank() ? sanitize(containerName) + "/" : "")
                + safeFolder + "/" + safeName;
        } else {
            targetDir = rootDir;
            urlPath = URL_PREFIX + (containerName != null && !containerName.isBlank() ? sanitize(containerName) + "/" : "")
                + safeName;
        }
        Files.createDirectories(targetDir);
        Path target = uniqueTarget(targetDir, safeName);
        Files.copy(file.getInputStream(), target);
        return SasUrlResponse.builder()
                .blobUrl(urlPath)
                .fileName(file.getOriginalFilename())
                .build();
    }

    @Override
    public Resource loadFile(String blobUrl) {
        Path dir = resolveLocalDir(blobUrl);
        if (dir == null || !Files.isDirectory(dir)) {
            return null;
        }
        try (var stream = Files.walk(dir)) {
            Path file = stream
                    .filter(Files::isRegularFile)
                    .findFirst()
                    .orElse(null);
            if (file == null) {
                return null;
            }
            return new UrlResource(file.toUri());
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void deleteFile(String blobUrl) {
        Path dir = resolveLocalDir(blobUrl);
        if (dir == null) {
            return;
        }
        try {
            try (var stream = Files.list(dir)) {
                stream.forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                    }
                });
            }
            Files.deleteIfExists(dir);
        } catch (IOException ignored) {
        }
    }

    private Path uniqueTarget(Path targetDir, String safeName) {
        Path candidate = targetDir.resolve(safeName);
        int dot = safeName.lastIndexOf('.');
        String base = dot > 0 ? safeName.substring(0, dot) : safeName;
        String ext = dot > 0 ? safeName.substring(dot) : "";
        int c = 1;
        while (Files.exists(candidate)) {
            candidate = targetDir.resolve(base + "_" + System.currentTimeMillis() + (c > 1 ? "_" + c : "") + ext);
            c++;
        }
        return candidate;
    }

    private Path resolveLocalDir(String blobUrl) {
        if (blobUrl == null) return null;
        String marker = "/uploads/";
        int idx = blobUrl.indexOf(marker);
        if (idx < 0) return null;
        String rest = blobUrl.substring(idx + marker.length());
        String uuid = rest.split("[/\\\\]")[0];
        if (uuid == null || uuid.isEmpty()) return null;
        return Paths.get(storageDir).toAbsolutePath().normalize().resolve(uuid).normalize();
    }

    private String sanitize(String name) {
        if (name == null) return "file";
        String cleaned = name.replaceAll("[/\\\\]", "_").trim();
        return cleaned.isEmpty() ? "file" : cleaned;
    }
}
