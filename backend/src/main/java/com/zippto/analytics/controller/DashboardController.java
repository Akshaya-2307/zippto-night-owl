package com.zippto.analytics.controller;

import com.zippto.analytics.dto.AnalyticsFilter;
import com.zippto.analytics.service.BusinessQuestionsService;
import com.zippto.analytics.service.ContributionMarginService;
import com.zippto.analytics.service.OrderAnalyticsService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final OrderAnalyticsService orderService;
    private final ContributionMarginService marginService;
    private final BusinessQuestionsService questionsService;

    public DashboardController(
        OrderAnalyticsService orderService,
        ContributionMarginService marginService,
        BusinessQuestionsService questionsService
    ) {
        this.orderService = orderService;
        this.marginService = marginService;
        this.questionsService = questionsService;
    }

    @GetMapping("/filters")
    public Map<String, Object> getFilterOptions() {
        return orderService.getFilterOptions();
    }

    @GetMapping("/overview")
    public Map<String, Object> getOverview(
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
        return orderService.getOverview(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period),
            marginService
        );
    }

    @GetMapping("/city-performance")
    public List<Map<String, Object>> getCityPerformance(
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
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period)
        );
    }

    @GetMapping("/hourly-performance")
    public List<Map<String, Object>> getHourlyPerformance(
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
        return orderService.getHourlyPerformance(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period)
        );
    }

    @GetMapping("/weekly-performance")
    public List<Map<String, Object>> getWeeklyPerformance(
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
        return orderService.getWeeklyPerformance(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period)
        );
    }

    @GetMapping("/business-questions")
    public List<Map<String, Object>> getBusinessQuestions() {
        return questionsService.getAll12Answers();
    }
}
