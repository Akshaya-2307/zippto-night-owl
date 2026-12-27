package com.zippto.analytics.service;

import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Generates consistent, backend-verified CSV exports and unified report payloads
 * for all 6 management report types plus the 12 Business Questions audit table.
 */
@Service
public class ReportExportService {

    private final BusinessQuestionsService questionsService;
    private final OrderAnalyticsService orderService;
    private final ContributionMarginService marginService;
    private final ExperimentAnalysisService experimentService;
    private final DataQualityService dqService;
    private AnalyticsCacheService analyticsCache;

    public ReportExportService(
        BusinessQuestionsService questionsService,
        OrderAnalyticsService orderService,
        ContributionMarginService marginService,
        ExperimentAnalysisService experimentService,
        DataQualityService dqService
    ) {
        this.questionsService = questionsService;
        this.orderService = orderService;
        this.marginService = marginService;
        this.experimentService = experimentService;
        this.dqService = dqService;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getUnifiedReportsBundle() {
        return AnalyticsCacheService.cached(analyticsCache, "reports:bundle", "latest", this::computeUnifiedReportsBundle);
    }

    private Map<String, Object> computeUnifiedReportsBundle() {
        AnalyticsFilter postLaunch = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH");
        // Run independent heavy aggregations concurrently and share results across sections & 12 questions
        CompletableFuture<Map<String, Object>> ueFut = CompletableFuture.supplyAsync(() -> marginService.getContributionMarginSummary(postLaunch));
        CompletableFuture<List<Map<String, Object>>> cityFut = CompletableFuture.supplyAsync(() -> marginService.getMarginByCity(postLaunch));
        CompletableFuture<Map<String, Object>> expFut = CompletableFuture.supplyAsync(() -> experimentService.getSummary(null));
        CompletableFuture<List<Map<String, Object>>> expCityFut = CompletableFuture.supplyAsync(experimentService::getCityLevelEffects);
        CompletableFuture<Map<String, Object>> nvdFut = CompletableFuture.supplyAsync(() -> orderService.getNightVsDay(postLaunch));
        CompletableFuture<Map<String, Object>> dqFut = CompletableFuture.supplyAsync(dqService::getSummary);
        CompletableFuture<List<Map<String, Object>>> logsFut = CompletableFuture.supplyAsync(dqService::getCleaningLog);

        Map<String, Object> ue = ueFut.join();
        List<Map<String, Object>> cities = cityFut.join();
        Map<String, Object> exp = expFut.join();
        Map<String, Object> overview = orderService.getOverview(postLaunch, marginService, ue);
        List<Map<String, Object>> questions = questionsService.getAll12Answers(ue, cities, exp);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("questions", questions);
        out.put("executiveOverview", overview);
        out.put("nightVsDay", nvdFut.join());
        out.put("cityComparison", cities);
        out.put("unitEconomics", ue);
        out.put("experimentSummary", exp);
        out.put("experimentByCity", expCityFut.join());
        out.put("dataQualitySummary", dqFut.join());
        out.put("cleaningLogs", logsFut.join());
        return out;
    }

    public ExportedCsv exportCsv(String type) {
        String key = type == null ? "questions" : type.trim().toLowerCase(Locale.ROOT);
        return switch (key) {
            case "executive" -> buildExecutiveCsv();
            case "business", "night-vs-day" -> buildBusinessPerformanceCsv();
            case "cities" -> buildCitiesCsv();
            case "unit-economics" -> buildUnitEconomicsCsv();
            case "experiment" -> buildExperimentCsv();
            case "data-quality" -> buildDataQualityCsv();
            default -> buildQuestionsCsv();
        };
    }

    private ExportedCsv buildQuestionsCsv() {
        List<Map<String, Object>> rows = questionsService.getAll12Answers();
        StringBuilder csv = new StringBuilder("Code,Metric Name,Calculated Result,Date Range,Population,API Endpoint,Explanation,SQL Query\n");
        for (Map<String, Object> r : rows) {
            csv.append(cell(r.get("code"))).append(",")
                .append(cell(r.get("metricName"))).append(",")
                .append(cell(r.get("resultDisplay"))).append(",")
                .append(cell(r.get("dateRange"))).append(",")
                .append(cell(r.get("population"))).append(",")
                .append(cell(r.get("apiEndpoint"))).append(",")
                .append(cell(r.get("explanation"))).append(",")
                .append(cell(r.get("sqlQuery"))).append("\n");
        }
        return new ExportedCsv("zippto_12_business_questions.csv", csv.toString());
    }

    private ExportedCsv buildExecutiveCsv() {
        AnalyticsFilter f = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH");
        Map<String, Object> ov = orderService.getOverview(f, marginService);
        StringBuilder csv = new StringBuilder("Metric,Value\n");
        ov.forEach((k, v) -> csv.append(cell(k)).append(",").append(cell(v)).append("\n"));
        return new ExportedCsv("zippto_executive_summary.csv", csv.toString());
    }

    private ExportedCsv buildBusinessPerformanceCsv() {
        AnalyticsFilter f = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "ALL");
        List<Map<String, Object>> weekly = orderService.getWeeklyPerformance(f);
        StringBuilder csv = new StringBuilder("Week,Start Date,End Date,Post Launch,Total Orders,Night Orders,Day Orders,Night Share %,Gross GMV,Refunds,Net GMV,Net Revenue,AOV,On-Time %\n");
        for (Map<String, Object> w : weekly) {
            csv.append(cell(w.get("weekNumber"))).append(",")
                .append(cell(w.get("weekStart"))).append(",")
                .append(cell(w.get("weekEnd"))).append(",")
                .append(cell(w.get("isPostLaunch"))).append(",")
                .append(cell(w.get("totalOrders"))).append(",")
                .append(cell(w.get("nightOrders"))).append(",")
                .append(cell(w.get("dayOrders"))).append(",")
                .append(cell(w.get("nightSharePct"))).append(",")
                .append(cell(w.get("grossGmv"))).append(",")
                .append(cell(w.get("refunds"))).append(",")
                .append(cell(w.get("netGmv"))).append(",")
                .append(cell(w.get("netRevenue"))).append(",")
                .append(cell(w.get("aov"))).append(",")
                .append(cell(w.get("onTimePct"))).append("\n");
        }
        return new ExportedCsv("zippto_business_performance_weekly.csv", csv.toString());
    }

    private ExportedCsv buildCitiesCsv() {
        AnalyticsFilter f = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH");
        List<Map<String, Object>> cities = marginService.getMarginByCity(f);
        StringBuilder csv = new StringBuilder("Rank,City,Orders,Night Orders,Day Orders,Night Share %,Gross GMV,Refunds,Net GMV,Net Revenue,Rider Cost,Packaging Cost,Store-Night Cost,Contribution Margin,Night CM,Night CM/Order,On-Time %,Refund Rate %,Repeat Rate %\n");
        for (Map<String, Object> c : cities) {
            csv.append(cell(c.get("rank"))).append(",")
                .append(cell(c.get("city"))).append(",")
                .append(cell(c.get("orders"))).append(",")
                .append(cell(c.get("nightOrders"))).append(",")
                .append(cell(c.get("dayOrders"))).append(",")
                .append(cell(c.get("nightOrderSharePct"))).append(",")
                .append(cell(c.get("grossGmv"))).append(",")
                .append(cell(c.get("refunds"))).append(",")
                .append(cell(c.get("netGmv"))).append(",")
                .append(cell(c.get("netRevenue"))).append(",")
                .append(cell(c.get("riderCost"))).append(",")
                .append(cell(c.get("packagingCost"))).append(",")
                .append(cell(c.get("storeNightCost"))).append(",")
                .append(cell(c.get("contributionMargin"))).append(",")
                .append(cell(c.get("nightContributionMargin"))).append(",")
                .append(cell(c.get("nightMarginPerOrder"))).append(",")
                .append(cell(c.get("onTimePct"))).append(",")
                .append(cell(c.get("refundRatePct"))).append(",")
                .append(cell(c.get("repeatRatePct"))).append("\n");
        }
        return new ExportedCsv("zippto_city_comparison_report.csv", csv.toString());
    }

    private ExportedCsv buildUnitEconomicsCsv() {
        AnalyticsFilter f = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH");
        Map<String, Object> cm = marginService.getContributionMarginSummary(f);
        @SuppressWarnings("unchecked") List<Map<String, Object>> segs = (List<Map<String, Object>>) cm.getOrDefault("segments", List.of());
        StringBuilder csv = new StringBuilder("Segment,Orders,GMV,Discounts,Delivery Fees,Net Revenue,Rider Cost,Packaging Cost,Store-Night Cost,Contribution Margin,Margin Per Order,Margin Before Fixed Per Order\n");
        for (Map<String, Object> s : segs) {
            csv.append(cell(s.get("segment"))).append(",")
                .append(cell(s.get("orders"))).append(",")
                .append(cell(s.get("gmv"))).append(",")
                .append(cell(s.get("discounts"))).append(",")
                .append(cell(s.get("deliveryFees"))).append(",")
                .append(cell(s.get("netRevenue"))).append(",")
                .append(cell(s.get("riderCost"))).append(",")
                .append(cell(s.get("packagingCost"))).append(",")
                .append(cell(s.get("storeNightCost"))).append(",")
                .append(cell(s.get("contributionMargin"))).append(",")
                .append(cell(s.get("marginPerOrder"))).append(",")
                .append(cell(s.get("marginBeforeFixedPerOrder"))).append("\n");
        }
        return new ExportedCsv("zippto_unit_economics_report.csv", csv.toString());
    }

    private ExportedCsv buildExperimentCsv() {
        Map<String, Object> exp = experimentService.getSummary(null);
        @SuppressWarnings("unchecked") List<Map<String, Object>> metrics = (List<Map<String, Object>>) exp.getOrDefault("metrics", List.of());
        StringBuilder csv = new StringBuilder("Metric,Test,Treatment Mean,Control Mean,Absolute Diff,Relative Lift %,95% CI Low,95% CI High,p-value,Effect Size,Significant\n");
        for (Map<String, Object> m : metrics) {
            csv.append(cell(m.get("metric"))).append(",")
                .append(cell(m.get("test"))).append(",")
                .append(cell(m.get("treatmentMean"))).append(",")
                .append(cell(m.get("controlMean"))).append(",")
                .append(cell(m.get("diff"))).append(",")
                .append(cell(m.get("relativeLiftPct"))).append(",")
                .append(cell(m.get("ci95Low"))).append(",")
                .append(cell(m.get("ci95High"))).append(",")
                .append(cell(m.get("pValueDisplay"))).append(",")
                .append(cell(m.get("cohensD"))).append(",")
                .append(cell(m.get("significant"))).append("\n");
        }
        return new ExportedCsv("zippto_experiment_results.csv", csv.toString());
    }

    private ExportedCsv buildDataQualityCsv() {
        List<Map<String, Object>> logs = dqService.getCleaningLog();
        StringBuilder csv = new StringBuilder("ID,Run ID,Stage,Issue Type,Records Affected,Description,Details\n");
        for (Map<String, Object> l : logs) {
            csv.append(cell(l.get("id"))).append(",")
                .append(cell(l.get("importRunId"))).append(",")
                .append(cell(l.get("stage"))).append(",")
                .append(cell(l.get("issueType"))).append(",")
                .append(cell(l.get("recordsAffected"))).append(",")
                .append(cell(l.get("description"))).append(",")
                .append(cell(l.get("sampleDetails"))).append("\n");
        }
        return new ExportedCsv("zippto_data_quality_report.csv", csv.toString());
    }

    static String cell(Object v) {
        if (v == null) return "\"\"";
        String s = v.toString();
        // Neutralize spreadsheet formula injection (CWE-1236) on non-numeric strings
        if (!s.isEmpty() && !(v instanceof Number) && !s.matches("^-?\\d+(\\.\\d+)?$")) {
            char first = s.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                s = "'" + s;
            }
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    public record ExportedCsv(String filename, String content) {}
}
