package com.generalform.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks per-job progress of bulk email sends so the frontend can poll
 * how many mails have gone out while the batch job is still running.
 * Once the job completes it also carries the final result (or error),
 * so the frontend can pick it up from the same polling endpoint.
 *
 * A job that stops reporting progress for {@link #STALE_MS} is surfaced as
 * finished-with-error by {@link #snapshot(String)} (e.g. after a worker
 * restart), without discarding a result that may still arrive later.
 */
public final class EmailSendProgressTracker {

    private static final Map<String, Progress> JOBS = new ConcurrentHashMap<>();
    private static final long MAX_AGE_MS = 30L * 60L * 1000L;
    private static final long STALE_MS = 10L * 60L * 1000L;

    private EmailSendProgressTracker() {
    }

    public static final class Progress {
        private final int total;
        private volatile long lastActivity = System.currentTimeMillis();
        private final AtomicInteger processed = new AtomicInteger();
        private final AtomicInteger sent = new AtomicInteger();
        private final AtomicInteger failed = new AtomicInteger();
        private final AtomicInteger skipped = new AtomicInteger();
        private volatile boolean running;
        private volatile boolean done;
        private volatile Object result;
        private volatile String error;

        private Progress(int total) {
            this.total = total;
        }

        /** Called by the worker when the job leaves the queue and starts sending. */
        public void markRunning() {
            running = true;
            lastActivity = System.currentTimeMillis();
        }

        public void recordSent() {
            sent.incrementAndGet();
            processed.incrementAndGet();
            lastActivity = System.currentTimeMillis();
        }

        public void recordFailed() {
            failed.incrementAndGet();
            processed.incrementAndGet();
            lastActivity = System.currentTimeMillis();
        }

        public void recordSkipped() {
            skipped.incrementAndGet();
            processed.incrementAndGet();
            lastActivity = System.currentTimeMillis();
        }

        public void finish(Object result) {
            this.result = result;
            this.lastActivity = System.currentTimeMillis();
            this.done = true;
        }

        public void fail(String error) {
            this.error = error;
            this.lastActivity = System.currentTimeMillis();
            this.done = true;
        }

        public boolean isDone() {
            return done;
        }

        public Map<String, Object> snapshot() {
            // Only a job that has actually started can be considered stuck;
            // a queued job may legitimately sit idle for a long time.
            boolean stale = running && !done && System.currentTimeMillis() - lastActivity > STALE_MS;
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("total", total);
            map.put("processed", processed.get());
            map.put("sent", sent.get());
            map.put("failed", failed.get());
            map.put("skipped", skipped.get());
            map.put("done", done || stale);
            if (result != null) {
                map.put("result", result);
            }
            if (error != null) {
                map.put("error", error);
            } else if (stale) {
                map.put("error", "The send job stopped responding (server restart or timeout). Check Send History before retrying.");
            }
            return map;
        }
    }

    public static Progress start(String jobId, int total) {
        if (jobId == null || jobId.isBlank()) {
            return null;
        }
        JOBS.entrySet().removeIf((entry) ->
                System.currentTimeMillis() - entry.getValue().lastActivity > MAX_AGE_MS);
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
