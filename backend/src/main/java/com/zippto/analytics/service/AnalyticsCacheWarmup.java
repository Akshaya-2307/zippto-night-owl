package com.zippto.analytics.service;

import com.zippto.analytics.dto.AnalyticsFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * Non-blocking post-startup warmup of core POST_LAUNCH / ALL analytical caches so the very
 * first user navigation after boot / Railway wake-up avoids cold InnoDB & JDBC overhead.
 */
@Component
public class AnalyticsCacheWarmup {

    private static final Logger log = LoggerFactory.getLogger(AnalyticsCacheWarmup.class);

    private final JdbcTemplate jdbc;
    private final OrderAnalyticsService orderService;
    private final ContributionMarginService marginService;
    private final ExperimentAnalysisService experimentService;
    private final CustomerAnalyticsService customerService;
    private final DeliveryPerformanceService deliveryService;
    private final ForecastService forecastService;
    private final DataQualityService dqService;

    @Value("${zippto.cache.warmup.enabled:true}")
    private boolean warmupEnabled;

    public AnalyticsCacheWarmup(
        JdbcTemplate jdbc,
        OrderAnalyticsService orderService,
        ContributionMarginService marginService,
        ExperimentAnalysisService experimentService,
        CustomerAnalyticsService customerService,
        DeliveryPerformanceService deliveryService,
        ForecastService forecastService,
        DataQualityService dqService
    ) {
        this.jdbc = jdbc;
        this.orderService = orderService;
        this.marginService = marginService;
        this.experimentService = experimentService;
        this.customerService = customerService;
        this.deliveryService = deliveryService;
        this.forecastService = forecastService;
        this.dqService = dqService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmupAsync() {
        if (!warmupEnabled) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            long start = System.currentTimeMillis();
            try {
                Long count = jdbc.queryForObject("SELECT COUNT(*) FROM orders LIMIT 1", Long.class);
                if (count == null || count == 0L) {
                    return;
                }
                AnalyticsFilter post = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH");
                AnalyticsFilter all = AnalyticsFilter.of(null, null, null, null, null, null, null, null, "ALL");

                CompletableFuture.allOf(
                    CompletableFuture.runAsync(orderService::getFilterOptions),
                    CompletableFuture.runAsync(() -> orderService.getOverview(post, marginService)),
                    CompletableFuture.runAsync(() -> orderService.getWeeklyPerformance(all)),
                    CompletableFuture.runAsync(() -> orderService.getHourlyPerformance(post)),
                    CompletableFuture.runAsync(() -> orderService.getNightVsDay(post)),
                    CompletableFuture.runAsync(() -> marginService.getContributionMarginSummary(post)),
                    CompletableFuture.runAsync(() -> marginService.getMarginByCity(post)),
                    CompletableFuture.runAsync(() -> marginService.getMarginByHour(post)),
                    CompletableFuture.runAsync(() -> marginService.getMarginByStore(post)),
                    CompletableFuture.runAsync(() -> experimentService.getSummary(null)),
                    CompletableFuture.runAsync(experimentService::getCityLevelEffects),
                    CompletableFuture.runAsync(() -> experimentService.getWeeklyEffect(null)),
                    CompletableFuture.runAsync(experimentService::getRandomizationCheck),
                    CompletableFuture.runAsync(() -> customerService.getRepeatRate(post)),
                    CompletableFuture.runAsync(() -> customerService.getNightRepeatRate(post)),
                    CompletableFuture.runAsync(() -> customerService.getCustomerBehavior(post)),
                    CompletableFuture.runAsync(() -> deliveryService.getOnTimePerformance(post)),
                    CompletableFuture.runAsync(() -> forecastService.forecastNightDemand(null)),
                    CompletableFuture.runAsync(dqService::getSummary)
                ).join();

                log.info("Zippto analytics cache warmed cleanly in {} ms", System.currentTimeMillis() - start);
            } catch (Exception ex) {
                log.debug("Background cache warmup skipped ({})", ex.getMessage());
            }
        });
    }
}
