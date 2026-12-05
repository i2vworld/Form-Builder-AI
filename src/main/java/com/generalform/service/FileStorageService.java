package com.generalform.service;

import com.generalform.dto.SasUrlResponse;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

public interface FileStorageService {

    SasUrlResponse uploadFile(MultipartFile file) throws IOException;

    SasUrlResponse uploadFile(MultipartFile file, String folderName) throws IOException;

    SasUrlResponse uploadFile(MultipartFile file, String containerName, String folderName) throws IOException;

    void deleteFile(String blobUrl);

    Resource loadFile(String blobUrl);

    default InputStream openFileStream(String blobUrl) throws IOException {
        Resource resource = loadFile(blobUrl);
        if (resource == null || !resource.exists()) return null;
        return resource.getInputStream();
    }
}
