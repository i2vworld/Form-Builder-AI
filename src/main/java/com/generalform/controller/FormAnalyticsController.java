package com.generalform.controller;

import com.generalform.dto.AnalyticsAskRequest;
import com.generalform.dto.AnalyticsAskResponse;
import com.generalform.service.FormAnalyticsAssistantService;
import com.generalform.service.FormAnalyticsAuthorizationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/forms/{formId}/analytics")
@RequiredArgsConstructor
public class FormAnalyticsController {

    private final FormAnalyticsAssistantService assistantService;
    private final FormAnalyticsAuthorizationService authorizationService;

    @PostMapping("/ask")

    public ResponseEntity<AnalyticsAskResponse> ask(
            @PathVariable UUID formId,
            @Valid @RequestBody AnalyticsAskRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        authorizationService.requireFormAnalyticsAdminAccess(authorization);
        return ResponseEntity.ok(assistantService.ask(formId, request));
    }
}
