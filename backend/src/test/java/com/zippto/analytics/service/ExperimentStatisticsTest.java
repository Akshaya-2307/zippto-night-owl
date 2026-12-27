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

    @Test
    void reproducesNullEffectOnNightAovWelchTest() {
        // Reproduces observed Night AOV variance parity: T=475.54 (SD 226.66, n=15754) vs C=474.54 (SD 225.13, n=13589)
        long nT = 15754, nC = 13589;
        double sumT = nT * 475.5359;
        double sumC = nC * 474.5427;
        double sumSqT = (nT - 1) * 226.66 * 226.66 + (sumT * sumT) / nT;
        double sumSqC = (nC - 1) * 225.13 * 225.13 + (sumC * sumC) / nC;
        Map<String, Object> res = ExperimentAnalysisService.welchTest("Night AOV", nT, sumT, sumSqT, nC, sumC, sumSqC, 2);
        assertFalse((boolean) res.get("significant"));
        assertEquals(0.71, Math.round((double) res.get("pValue") * 100.0) / 100.0);
        assertTrue((double) res.get("ci95Low") < 0 && (double) res.get("ci95High") > 0);
    }

    @Test
    void neutralizesCsvFormulaInjectionWhileKeepingNegativeNumbers() {
        assertEquals("\"-631513.43\"", ReportExportService.cell("-631513.43"));
        assertEquals("\"-21.52\"", ReportExportService.cell(-21.52));
        assertEquals("\"'=CMD|'/C calc'!A0\"", ReportExportService.cell("=CMD|'/C calc'!A0"));
        assertEquals("\"'+SUM(A1:A2)\"", ReportExportService.cell("+SUM(A1:A2)"));
    }
}
