package com.zippto.analytics.controller;

import com.zippto.analytics.dto.AnalyticsFilter;
import com.zippto.analytics.service.OrderAnalyticsService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrdersController {

    private final OrderAnalyticsService orderService;

    public OrdersController(OrderAnalyticsService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public Map<String, Object> getOrders(
        @RequestParam(required = false) String city,
        @RequestParam(required = false) String startDate,
        @RequestParam(required = false) String endDate,
        @RequestParam(required = false) Integer week,
        @RequestParam(required = false) String hourBand,
        @RequestParam(required = false) String nightDay,
        @RequestParam(required = false) String experimentGroup,
        @RequestParam(required = false) String storeId,
        @RequestParam(required = false) String period,
        @RequestParam(required = false) String search,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size
    ) {
        return orderService.getOrdersPage(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period),
            page, size, search
        );
    }

    @GetMapping("/summary")
    public Map<String, Object> getSummary() {
        return orderService.getOrdersSummary();
    }

    @GetMapping("/night-vs-day")
    public Map<String, Object> getNightVsDay(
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
        return orderService.getNightVsDay(
            AnalyticsFilter.of(city, startDate, endDate, week, hourBand, nightDay, experimentGroup, storeId, period)
        );
    }
}
