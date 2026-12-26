package com.zippto.analytics.controller;

import com.zippto.analytics.dto.AnalyticsFilter;
import com.zippto.analytics.service.*;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RemainingAnalyticsControllers {

    private final CustomerAnalyticsService customerService;
    private final DeliveryPerformanceService deliveryService;
    private final ExperimentAnalysisService experimentService;
    private final ForecastService forecastService;
    private final AiAnalyticsService aiService;
    private final ReportExportService reportExportService;

    public RemainingAnalyticsControllers(
        CustomerAnalyticsService customerService,
        DeliveryPerformanceService deliveryService,
        ExperimentAnalysisService experimentService,
        ForecastService forecastService,
        AiAnalyticsService aiService,
        ReportExportService reportExportService
    ) {
        this.customerService = customerService;
        this.deliveryService = deliveryService;
        this.experimentService = experimentService;
        this.forecastService = forecastService;
        this.aiService = aiService;
        this.reportExportService = reportExportService;
    }

    // CUSTOMERS
    @GetMapping("/customers/repeat-rate")
    public Map<String, Object> getRepeatRate(
        @RequestParam(required = false) String city,
        @RequestParam(required = false) String startDate,
        @RequestParam(required = false) String endDate,
        @RequestParam(required = false) Integer week,
        @RequestParam(required = false) String hourBand,
        @RequestParam(required = false) String nightDay,
        @RequestParam(required = false) String experimentGroup,
        @RequestParam(required = false) String storeId,
        @RequestParam(required = false) String period
    ) {
        return customerService.getRepeatRate(AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/customers/night-repeat-rate")
    public Map<String, Object> getNightRepeatRate(
        @RequestParam(required = false) String city,
        @RequestParam(required = false) String startDate,
        @RequestParam(required = false) String endDate,
        @RequestParam(required = false) Integer week,
        @RequestParam(required = false) String hourBand,
        @RequestParam(required = false) String nightDay,
        @RequestParam(required = false) String experimentGroup,
        @RequestParam(required = false) String storeId,
        @RequestParam(required = false) String period
    ) {
        return customerService.getNightRepeatRate(AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/customers/behavior")
    public Map<String, Object> getBehavior(
        @RequestParam(required = false) String city,
        @RequestParam(required = false) String startDate,
        @RequestParam(required = false) String endDate,
        @RequestParam(required = false) Integer week,
        @RequestParam(required = false) String hourBand,
        @RequestParam(required = false) String nightDay,
        @RequestParam(required = false) String experimentGroup,
        @RequestParam(required = false) String storeId,
        @RequestParam(required = false) String period
    ) {
        return customerService.getCustomerBehavior(AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    // DELIVERY
    @GetMapping("/delivery/on-time-performance")
    public Map<String, Object> getOnTimePerformance(
        @RequestParam(required = false) String city,
        @RequestParam(required = false) String startDate,
        @RequestParam(required = false) String endDate,
        @RequestParam(required = false) Integer week,
        @RequestParam(required = false) String hourBand,
        @RequestParam(required = false) String nightDay,
        @RequestParam(required = false) String experimentGroup,
        @RequestParam(required = false) String storeId,
        @RequestParam(required = false) String period
    ) {
        return deliveryService.getOnTimePerformance(AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    // EXPERIMENT
    @GetMapping("/experiment/summary")
    public Map<String, Object> getExperimentSummary(@RequestParam(required = false) String city) {
        return experimentService.getSummary(city);
    }

    @GetMapping("/experiment/by-city")
    public List<Map<String, Object>> getExperimentByCity() {
        return experimentService.getCityLevelEffects();
    }

    @GetMapping("/experiment/randomization-check")
    public Map<String, Object> getRandomizationCheck() {
        return experimentService.getRandomizationCheck();
    }

    @GetMapping("/experiment/significance")
    public Object getSignificance(@RequestParam(required = false) String city) {
        return experimentService.getSummary(city).get("metrics");
    }

    @GetMapping("/experiment/weekly-effect")
    public List<Map<String, Object>> getWeeklyEffect(@RequestParam(required = false) String city) {
        return experimentService.getWeeklyEffect(city);
    }

    // FORECAST
    @GetMapping("/forecast/night-demand")
    public Map<String, Object> getForecast(@RequestParam(required = false) String city) {
        return forecastService.forecastNightDemand(city);
    }

    // AI ASK THE DATA
    @PostMapping("/ai/ask")
    public Map<String, Object> askAi(@RequestBody Map<String, String> payload) {
        return aiService.ask(payload == null ? null : payload.get("question"));
    }

    // UNIFIED REPORT BUNDLE & CSV EXPORTS
    @GetMapping("/reports/summary")
    public Map<String, Object> getReportsSummary() {
        return reportExportService.getUnifiedReportsBundle();
    }

    @GetMapping("/reports/export/csv")
    public ResponseEntity<byte[]> exportReportCsv(@RequestParam(defaultValue = "questions") String type) {
        ReportExportService.ExportedCsv exported = reportExportService.exportCsv(type);
        byte[] bytes = exported.content().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + exported.filename())
            .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
            .body(bytes);
    }
}
