package com.generalform.audit;

import com.generalform.security.crypto.DataMaskingUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * AOP audit aspect: records every state-changing REST operation (POST/PUT/PATCH/DELETE)
 * into the tamper-evident audit trail. Argument payloads are JSON-serialized with PHI
 * masking (HIPAA-friendly logging). Audit failures never break the business operation.
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditAspect {

    private final AuditTrailService auditService;

    @Around("""
            (@annotation(org.springframework.web.bind.annotation.PostMapping)
             || @annotation(org.springframework.web.bind.annotation.PutMapping)
             || @annotation(org.springframework.web.bind.annotation.PatchMapping)
             || @annotation(org.springframework.web.bind.annotation.DeleteMapping))
            && @within(org.springframework.web.bind.annotation.RestController)
            """)
    public Object auditStateChangingOperations(ProceedingJoinPoint pjp) throws Throwable {
        long start = System.nanoTime();
        Throwable failure = null;
        Object result;
        try {
            result = pjp.proceed();
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            try {
                HttpServletRequest request = currentRequest();
                String action = pjp.getSignature().getDeclaringType().getSimpleName() + "." + pjp.getSignature().getName();
                String resource = pjp.getSignature().getDeclaringType().getSimpleName().replace("Controller", "");
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("args", maskArgs(pjp.getArgs()));
                detail.put("outcome", failure == null ? "SUCCESS" : "FAILED");
                detail.put("durationMs", Math.round((System.nanoTime() - start) / 1_000_000.0));
                if (failure != null) {
                    detail.put("error", failure.getClass().getSimpleName() + ": " + failure.getMessage());
                }
                String ip = request == null ? null : request.getRemoteAddr();
                auditService.record(currentActor(), action, resource, extractResourceId(pjp.getArgs()), detail, ip);
            } catch (Exception e) {
                log.warn("Audit recording failed for {}: {}", pjp.getSignature(), e.getMessage());
            }
        }
        return result;
    }

    private Object[] maskArgs(Object[] args) {
        if (args == null) {
            return new Object[0];
        }
        Object[] masked = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof MultipartFile file) {
                masked[i] = Map.of("file", file.getOriginalFilename(), "size", file.getSize());
            } else if (arg instanceof String s) {
                masked[i] = DataMaskingUtil.mask(s);
            } else {
                masked[i] = DataMaskingUtil.mask(arg);
            }
        }
        return masked;
    }

    private String extractResourceId(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof UUID id) {
                return id.toString();
            }
            if (arg instanceof String s && s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
                return s;
            }
        }
        return null;
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs == null ? null : attrs.getRequest();
    }

    private String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            return auth.getName();
        }
        return "ANONYMOUS";
    }
}
