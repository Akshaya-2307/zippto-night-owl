package com.zippto.analytics.service;

import com.zippto.analytics.dto.AnalyticsFilter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AiAnalyticsServiceTest {

    private AiAnalyticsService createStubbedAiService() {
        JdbcTemplate dummyJdbc = new JdbcTemplate();
        ContributionMarginService marginStub = new ContributionMarginService(dummyJdbc) {
            @Override
            public Map<String, Object> getContributionMarginSummary(AnalyticsFilter f) {
                Map<String, Object> night = new LinkedHashMap<>();
                night.put("segment", "NIGHT");
                night.put("orders", 29343L);
                night.put("gmv", 13940154.26);
                night.put("discounts", 318078.94);
                night.put("deliveryFees", 339725.00);
                night.put("netRevenue", 3336581.57);
                night.put("riderCost", 1701894.00);
                night.put("packagingCost", 205401.00);
                night.put("storeNightCost", 2060800.00);
                night.put("contributionMargin", -631513.43);
                night.put("marginPerOrder", -21.52);

                Map<String, Object> day = new LinkedHashMap<>();
                day.put("segment", "DAY");
                day.put("orders", 144383L);
                day.put("riderCost", 5026270.00);
                day.put("packagingCost", 1010681.00);

                Map<String, Object> m = new LinkedHashMap<>();
                m.put("totalOrders", 173726L);
                m.put("totalGmv", 97003805.44);
                m.put("totalNetRevenue", 23403846.33);
                m.put("totalRiderCost", 6728164.00);
                m.put("storeNightCost", 2060800.00);
                m.put("nightContributionMargin", -631513.43);
                m.put("nightMarginPerOrder", -21.52);
                m.put("dayContributionMargin", 14030313.76);
                m.put("dayMarginPerOrder", 97.17);
                m.put("marginPerOrder", 77.13);
                m.put("segments", List.of(night, day));
                return m;
            }

            @Override
            public List<Map<String, Object>> getMarginByCity(AnalyticsFilter f) {
                return new ArrayList<>(List.of(
                    Map.of("city", "Hyderabad", "nightOrders", 5061L, "nightContributionMargin", -263896.17, "nightMarginPerOrder", -52.14, "nightVarMarginPerOrder", 49.65, "storeNightCost", 515200.00, "netGmv", 16815852.52, "contributionMargin", 2147551.83, "onTimePct", 70.1),
                    Map.of("city", "Bengaluru", "nightOrders", 10070L, "nightContributionMargin", -17815.72, "nightMarginPerOrder", -1.77, "nightVarMarginPerOrder", 49.39, "storeNightCost", 515200.00, "netGmv", 32123771.74, "contributionMargin", 4824413.42, "onTimePct", 72.1)
                ));
            }
        };

        CustomerAnalyticsService customerStub = new CustomerAnalyticsService(dummyJdbc) {
            @Override
            public Map<String, Object> getCustomerBehavior(AnalyticsFilter f) {
                return Map.of(
                    "overlap", Map.of("pctNightBuyersAlsoOrderingDay", 86.31, "bothNightAndDayCustomers", 7740, "nightOnlyCustomers", 1228, "dayOnlyCustomers", 28612),
                    "segmentBehavior", List.of(
                        Map.ofEntries(
                            Map.entry("customerSegment", "Day Only"), Map.entry("customers", 28612),
                            Map.entry("totalOrders", 113541), Map.entry("totalNetRevenue", 15783041.49),
                            Map.entry("totalVarMargin", 11036060.49), Map.entry("varMarginPerUser", 385.71),
                            Map.entry("varMarginPerOrder", 97.20), Map.entry("avgPreLaunchOrders", 3.30),
                            Map.entry("avgPostLaunchDayOrders", 3.97), Map.entry("avgPostLaunchNightOrders", 0.0),
                            Map.entry("avgPostLaunchGmv", 2283.59)
                        ),
                        Map.ofEntries(
                            Map.entry("customerSegment", "Both Night & Day"), Map.entry("customers", 7740),
                            Map.entry("totalOrders", 56172), Map.entry("totalNetRevenue", 7168425.81),
                            Map.entry("totalVarMargin", 4232005.81), Map.entry("varMarginPerUser", 546.77),
                            Map.entry("varMarginPerOrder", 75.34), Map.entry("avgPreLaunchOrders", 4.10),
                            Map.entry("avgPostLaunchDayOrders", 3.98), Map.entry("avgPostLaunchNightOrders", 3.27),
                            Map.entry("avgPostLaunchGmv", 3846.84)
                        )
                    )
                );
            }
        };

        ExperimentAnalysisService expStub = new ExperimentAnalysisService(dummyJdbc) {
            @Override
            public Map<String, Object> getSummary(String city) {
                return Map.of(
                    "groups", Map.of(
                        "free_delivery", Map.of("assignedUsers", 21098),
                        "control", Map.of("assignedUsers", 20902)
                    ),
                    "nightOrdersPerUser", Map.of("treatmentMean", 0.746706, "controlMean", 0.650129, "diff", 0.096577, "relativeLiftPct", 14.85, "ci95Low", 0.06696, "ci95High", 0.12619, "pValueDisplay", "< 0.0001", "significant", true),
                    "totalOrdersPerUser", Map.of("treatmentMean", 4.2006, "controlMean", 4.0714, "diff", 0.1292, "relativeLiftPct", 3.17, "ci95Low", 0.0635, "ci95High", 0.1949, "pValueDisplay", "0.0001"),
                    "nightConversion", Map.of("treatmentMean", 21.53, "controlMean", 21.18, "diff", 0.35, "relativeLiftPct", 1.67, "pValueDisplay", "0.3773"),
                    "nightMarginPerUser", Map.of("treatmentMean", 27.82, "controlMean", 40.30, "diff", -12.48, "pValueDisplay", "< 0.0001"),
                    "nightAovComparison", Map.of("treatmentAov", 475.54, "controlAov", 474.54, "liftPct", 0.21, "pValueDisplay", "0.7072"),
                    "causalCaveat", "8-week horizon only."
                );
            }

            @Override
            public Map<String, Object> getRandomizationCheck() {
                return Map.of(
                    "srmCheck", Map.of("pValue", 0.3389),
                    "preTreatmentBalance", List.of(Map.of(), Map.of(), Map.of("diff", 1.05, "treatmentMean", 86.82, "controlMean", 85.77, "pValueDisplay", "0.0017"))
                );
            }

            @Override
            public List<Map<String, Object>> getWeeklyEffect(String city) {
                return List.of(Map.of("weekNumber", 9, "liftPct", 36.57), Map.of("weekNumber", 16, "liftPct", -0.03));
            }
        };

        return new AiAnalyticsService(
            marginStub,
            customerStub,
            expStub,
            new DeliveryPerformanceService(dummyJdbc),
            new RevenueAnalyticsService(dummyJdbc),
            new DataQualityService(dummyJdbc, null, null, null),
            new ForecastService(dummyJdbc)
        );
    }

    @Test
    void routesAllEightPhase9EvaluationQuestionsAccuratelyWithoutFallback() {
        AiAnalyticsService ai = createStubbedAiService();
        Map<String, String> expectedIntents = Map.of(
            "Which city has the worst night contribution margin?", "CITY_PROFITABILITY",
            "Is free delivery financially sustainable?", "EXPERIMENT_ANALYSIS",
            "Does night delivery increase order frequency?", "ORDER_FREQUENCY_ANALYSIS",
            "Which customer segment contributes the most margin?", "CUSTOMER_SEGMENT_MARGIN",
            "What are the largest cost drivers?", "COST_DRIVERS",
            "Which city should receive additional investment?", "CITY_INVESTMENT_PRIORITY",
            "What is the break-even order volume?", "BREAK_EVEN_ANALYSIS",
            "What are the major limitations of the experiment?", "EXPERIMENT_LIMITATIONS"
        );

        expectedIntents.forEach((question, expectedIntent) -> {
            Map<String, Object> res = ai.ask(question);
            assertEquals(expectedIntent, res.get("intent"), "Mismatch for question: " + question);
            assertEquals(true, res.get("grounded"));
            assertFalse(((List<?>) res.get("supportingMetrics")).isEmpty(), "Expected supporting metrics for: " + question);
        });
    }
}
