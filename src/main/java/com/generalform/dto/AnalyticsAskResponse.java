package com.generalform.dto;

import java.util.List;

public record AnalyticsAskResponse(
        String answer,
        int analyzedCount,
        List<Highlight> highlights,
        Chart chart) {

    public record Highlight(String label, String value) {
    }

    public record Chart(String title, String metricLabel, List<Point> data) {
    }

    public record Point(String label, double value) {
    }
}
