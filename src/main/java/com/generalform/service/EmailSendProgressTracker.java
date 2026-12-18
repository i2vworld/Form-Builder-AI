package com.generalform.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks per-job progress of bulk email sends so the frontend can poll
 * how many mails have gone out while the batch request is still running.
 */
public final class EmailSendProgressTracker {

    private static final Map<String, Progress> JOBS = new ConcurrentHashMap<>();
    private static final long MAX_AGE_MS = 30L * 60L * 1000L;

    private EmailSendProgressTracker() {
    }

    public static final class Progress {
        private final int total;
        private final long createdAt = System.currentTimeMillis();
        private final AtomicInteger processed = new AtomicInteger();
        private final AtomicInteger sent = new AtomicInteger();
        private final AtomicInteger failed = new AtomicInteger();
        private final AtomicInteger skipped = new AtomicInteger();
        private volatile boolean done;

        private Progress(int total) {
            this.total = total;
        }

        public void recordSent() {
            sent.incrementAndGet();
            processed.incrementAndGet();
        }

        public void recordFailed() {
            failed.incrementAndGet();
            processed.incrementAndGet();
        }

        public void recordSkipped() {
            skipped.incrementAndGet();
            processed.incrementAndGet();
        }

        public void finish() {
            done = true;
        }

        public Map<String, Object> snapshot() {
            return Map.of(
                    "total", total,
                    "processed", processed.get(),
                    "sent", sent.get(),
                    "failed", failed.get(),
                    "skipped", skipped.get(),
                    "done", done
            );
        }
    }

    public static Progress start(String jobId, int total) {
        if (jobId == null || jobId.isBlank()) {
            return null;
        }
        JOBS.entrySet().removeIf((entry) -> System.currentTimeMillis() - entry.getValue().createdAt > MAX_AGE_MS);
        Progress progress = new Progress(total);
        JOBS.put(jobId, progress);
        return progress;
    }

    public static Map<String, Object> snapshot(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return null;
        }
        Progress progress = JOBS.get(jobId);
        return progress == null ? null : progress.snapshot();
    }
}
