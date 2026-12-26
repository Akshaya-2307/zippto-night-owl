package com.zippto.analytics.controller;

import com.zippto.analytics.service.DataQualityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/data-quality")
public class DataQualityController {

    private final DataQualityService dqService;

    public DataQualityController(DataQualityService dqService) {
        this.dqService = dqService;
    }

    @GetMapping("/summary")
    public Map<String, Object> getSummary() {
        return dqService.getSummary();
    }

    @GetMapping("/issues")
    public List<Map<String, Object>> getIssues() {
        return dqService.getIssues();
    }

    @GetMapping("/cleaning-log")
    public List<Map<String, Object>> getCleaningLog() {
        return dqService.getCleaningLog();
    }
}
