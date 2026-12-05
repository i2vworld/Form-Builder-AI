package com.generalform.service;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import com.azure.storage.blob.models.BlobStorageException;
import com.azure.storage.blob.sas.BlobSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import com.generalform.dto.SasUrlResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "file.storage.type", havingValue = "azure")
public class AzureBlobStorageService implements FileStorageService {

    private final BlobServiceClient blobServiceClient;
    private final String azureContainerName;

    @Override
    public SasUrlResponse uploadFile(MultipartFile file) throws IOException {
        return uploadFile(file, null);
    }

    @Override
    public SasUrlResponse uploadFile(MultipartFile file, String folderName) throws IOException {
        return uploadFile(file, azureContainerName, folderName);
    }

    @Override
    public SasUrlResponse uploadFile(MultipartFile file, String containerName, String folderName) throws IOException {
        String container = (containerName != null && !containerName.isBlank()) ? containerName : azureContainerName;
        String safeName = sanitize(file.getOriginalFilename());
        String blobName;
        if (folderName != null && !folderName.isBlank()) {
            blobName = sanitize(folderName) + "/" + safeName;
        } else {
            blobName = safeName;
        }

        BlobContainerClient containerClient = blobServiceClient.getBlobContainerClient(container);
        containerClient.createIfNotExists();

        BlobClient blobClient = containerClient.getBlobClient(ensureUniqueName(containerClient, blobName));
        blobClient.upload(file.getInputStream(), file.getSize(), true);

        String sasUrl = generateSasUrl(blobClient);

        return SasUrlResponse.builder()
                .sasUrl(sasUrl)
                .blobUrl(sasUrl)
                .fileName(file.getOriginalFilename())
                .build();
    }

    @Override
    public void deleteFile(String blobUrl) {
        if (blobUrl == null || blobUrl.isEmpty()) return;

        try {
            String[] parts = parseContainerAndBlob(blobUrl);
            if (parts[1] == null) return;

            String container = (parts[0] != null) ? parts[0] : azureContainerName;
            BlobContainerClient containerClient = blobServiceClient.getBlobContainerClient(container);
            BlobClient blobClient = containerClient.getBlobClient(parts[1]);
            blobClient.deleteIfExists();
        } catch (BlobStorageException e) {
            // ignore
        }
    }

    @Override
    public Resource loadFile(String blobUrl) {
        if (blobUrl == null || blobUrl.isEmpty()) return null;

        try {
            String[] parts = parseContainerAndBlob(blobUrl);
            if (parts[1] == null) return null;

            String container = (parts[0] != null) ? parts[0] : azureContainerName;
            BlobContainerClient containerClient = blobServiceClient.getBlobContainerClient(container);
            BlobClient blobClient = containerClient.getBlobClient(parts[1]);

            if (!blobClient.exists()) return null;

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            blobClient.download(out);
            return new ByteArrayResource(out.toByteArray());
        } catch (BlobStorageException e) {
            return null;
        }
    }

    @Override
    public InputStream openFileStream(String blobUrl) {
        if (blobUrl == null || blobUrl.isBlank()) return null;

        try {
            String[] parts = parseContainerAndBlob(blobUrl);
            if (parts[1] == null) return null;

            String container = (parts[0] != null) ? parts[0] : azureContainerName;
            BlobClient blobClient = blobServiceClient
                    .getBlobContainerClient(container)
                    .getBlobClient(parts[1]);
            if (!blobClient.exists()) return null;
            return blobClient.openInputStream();
        } catch (BlobStorageException e) {
            return null;
        }
    }

    private String ensureUniqueName(BlobContainerClient containerClient, String blobName) {
        String candidate = blobName;
        int dot = blobName.lastIndexOf('.');
        String base = dot > 0 ? blobName.substring(0, dot) : blobName;
        String ext = dot > 0 ? blobName.substring(dot) : "";
        int c = 1;
        while (containerClient.getBlobClient(candidate).exists()) {
            candidate = base + "_" + System.currentTimeMillis() + (c > 1 ? "_" + c : "") + ext;
            c++;
        }
        return candidate;
    }

    private String generateSasUrl(BlobClient blobClient) {
        OffsetDateTime expiryTime = OffsetDateTime.now().plusYears(1);

        BlobSasPermission permission = new BlobSasPermission();
        permission.setReadPermission(true);

        BlobServiceSasSignatureValues sasValues = new BlobServiceSasSignatureValues(expiryTime, permission)
                .setStartTime(OffsetDateTime.now().minusMinutes(5));

        String sasToken = blobClient.generateSas(sasValues);
        return blobClient.getBlobUrl() + "?" + sasToken;
    }

    private String[] parseContainerAndBlob(String blobUrl) {
        try {
            URL url = new URL(blobUrl);
            String path = url.getPath();
            if (path.startsWith("/")) path = path.substring(1);
            int idx = path.indexOf('/');
            if (idx <= 0) return new String[]{null, null};
            String container = path.substring(0, idx);
            String blob = path.length() > idx + 1 ? path.substring(idx + 1) : null;
            return new String[]{container, blob};
        } catch (MalformedURLException e) {
            return new String[]{null, null};
        }
    }

    private String sanitize(String name) {
        if (name == null) return "file";
        String cleaned = name.replaceAll("[\\\\]", "_").replaceAll("/{2,}", "/").trim();
        return cleaned.isEmpty() ? "file" : cleaned;
    }
}
