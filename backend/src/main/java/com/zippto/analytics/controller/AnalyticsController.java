package com.zippto.analytics.controller;

import com.zippto.analytics.dto.AnalyticsFilter;
import com.zippto.analytics.service.ContributionMarginService;
import com.zippto.analytics.service.RevenueAnalyticsService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final RevenueAnalyticsService revenueService;
    private final ContributionMarginService marginService;

    public AnalyticsController(RevenueAnalyticsService revenueService, ContributionMarginService marginService) {
        this.revenueService = revenueService;
        this.marginService = marginService;
    }

    @GetMapping("/gmv")
    public Map<String, Object> getGmv(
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
        return revenueService.getGmvAnalytics(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/aov")
    public Map<String, Object> getAov(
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
        return revenueService.getAovAnalytics(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/refunds")
    public Map<String, Object> getRefunds(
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
        return revenueService.getRefundAnalytics(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/contribution-margin")
    public Map<String, Object> getContributionMargin(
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
        return marginService.getContributionMarginSummary(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/margin-by-city")
    public List<Map<String, Object>> getMarginByCity(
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
        return marginService.getMarginByCity(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/margin-by-hour")
    public Map<String, Object> getMarginByHour(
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
        return marginService.getMarginByHour(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @GetMapping("/margin-by-store")
    public List<Map<String, Object>> getMarginByStore(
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
        return marginService.getMarginByStore(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period));
    }

    @PostMapping("/what-if")
    public Map<String, Object> simulateWhatIf(@RequestBody Map<String, Object> req) {
        double riderPct = toDouble(req.get("riderCostChangePct"), 0);
        double fee = toDouble(req.get("deliveryFeeInr"), 25);
        double discPct = toDouble(req.get("discountPctChange"), 0);
        double volPct = toDouble(req.get("nightVolumeChangePct"), 0);
        double storePct = toDouble(req.get("storeCostChangePct"), 0);
        String city = req.get("city") == null ? null : req.get("city").toString();
        return marginService.simulateWhatIf(riderPct, fee, discPct, volPct, storePct, city);
    }

    private double toDouble(Object v, double fallback) {
        if (v == null) return fallback;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(v.toString()); } catch (NumberFormatException e) { return fallback; }
    }
}
