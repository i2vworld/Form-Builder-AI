package com.generalform.dto;

import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class SasUrlResponse {
    private String sasUrl;
    private String blobUrl;
    private String fileName;
}
