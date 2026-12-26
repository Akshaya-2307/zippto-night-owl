package com.zippto.analytics.service;

import org.junit.jupiter.api.Test;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExperimentStatisticsTest {

    @Test
    void detectsSignificantLiftInWelchTest() {
        // Two groups with clear mean difference: 0.75 vs 0.65 (sum of binary/count squared)
        Map<String, Object> res = ExperimentAnalysisService.welchTest(
            "Night Orders per User", 20000, 15000, 30000, 20000, 13000, 25000, 4
        );
        assertEquals(0.75, res.get("treatmentMean"));
        assertEquals(0.65, res.get("controlMean"));
        assertTrue((double) res.get("relativeLiftPct") > 15.0);
        assertTrue((boolean) res.get("significant"));
    }

    @Test
    void computesTwoProportionZTest() {
        Map<String, Object> res = ExperimentAnalysisService.proportionTest(
            "Conversion", 20000, 6000, 20000, 5000
        );
        assertEquals(30.0, res.get("treatmentMean"));
        assertEquals(25.0, res.get("controlMean"));
        assertEquals(5.0, res.get("diff"));
        assertEquals(20.0, res.get("relativeLiftPct"));
        assertTrue((boolean) res.get("significant"));
    }
}
