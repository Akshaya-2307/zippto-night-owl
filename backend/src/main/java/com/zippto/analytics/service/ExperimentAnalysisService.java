package com.zippto.analytics.service;

import org.apache.commons.math3.distribution.ChiSquaredDistribution;
import org.apache.commons.math3.distribution.NormalDistribution;
import org.apache.commons.math3.distribution.TDistribution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Intention-to-Treat (ITT) randomized experiment evaluation engine.
 * Treatment = free_delivery (INR 0 night delivery fee)
 * Control   = control (INR 25 night delivery fee)
 *
 * Denominator is ALWAYS all assigned users (including users with 0 orders).
 * Uses exact Apache Commons Math Welch's t-test, two-proportion z-test,
 * chi-square SRM test, 95% confidence intervals, and Cohen's d.
 */
@Service
public class ExperimentAnalysisService {

    private final JdbcTemplate jdbc;
    private static final NormalDistribution STANDARD_NORMAL = new NormalDistribution();
    private AnalyticsCacheService analyticsCache;

    public ExperimentAnalysisService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getSummary(String city) {
        String key = hasCity(city) ? city.trim() : "ALL";
        return AnalyticsCacheService.cached(analyticsCache, "exp:summary", key, () -> computeSummary(city));
    }

    private Map<String, Object> computeSummary(String city) {
        String citySql = hasCity(city) ? " WHERE c.city = ? " : "";
        String orderCityJoin = hasCity(city) ? " AND o.city = ? " : "";
        Object[] params = hasCity(city) ? new Object[]{city} : new Object[]{};

        String sql = """
            SELECT
                ea.experiment_group AS grp,
                COUNT(*) AS n,
                SUM(CASE WHEN COALESCE(p.nightOrders, 0) > 0 THEN 1 ELSE 0 END) AS nightConverters,
                SUM(CASE WHEN COALESCE(p.totalOrders, 0) > 0 THEN 1 ELSE 0 END) AS anyConverters,
                SUM(CASE WHEN COALESCE(p.nightOrders, 0) >= 2 THEN 1 ELSE 0 END) AS nightRepeaters,
                SUM(COALESCE(p.nightOrders, 0)) AS sumNightOrders,
                SUM(POWER(COALESCE(p.nightOrders, 0), 2)) AS sumSqNightOrders,
                SUM(COALESCE(p.totalOrders, 0)) AS sumTotalOrders,
                SUM(POWER(COALESCE(p.totalOrders, 0), 2)) AS sumSqTotalOrders,
                SUM(COALESCE(p.dayOrders, 0)) AS sumDayOrders,
                SUM(COALESCE(p.nightGmv, 0)) AS sumNightGmv,
                SUM(POWER(COALESCE(p.nightGmv, 0), 2)) AS sumSqNightGmv,
                SUM(COALESCE(p.sumSqNightOrderGmv, 0)) AS sumSqNightOrderGmv,
                SUM(COALESCE(p.nightGmv, 0) * COALESCE(p.nightOrders, 0)) AS sumProdNightGmvOrders,
                SUM(COALESCE(p.nightVarCm, 0)) AS sumNightVarCm,
                SUM(POWER(COALESCE(p.nightVarCm, 0), 2)) AS sumSqNightVarCm,
                SUM(COALESCE(p.totalVarCm, 0)) AS sumTotalVarCm,
                SUM(POWER(COALESCE(p.totalVarCm, 0), 2)) AS sumSqTotalVarCm
            FROM experiment_assignments ea
            JOIN customers c ON c.customer_id = ea.customer_id
            LEFT JOIN (
                SELECT
                    o.customer_id,
                    COUNT(*) AS totalOrders,
                    SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightOrders,
                    SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END) AS dayOrders,
                    SUM(CASE WHEN o.is_night = 1 THEN o.gmv ELSE 0 END) AS nightGmv,
                    SUM(CASE WHEN o.is_night = 1 THEN POWER(o.gmv, 2) ELSE 0 END) AS sumSqNightOrderGmv,
                    SUM(CASE WHEN o.is_night = 1
                        THEN (cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order)
                        ELSE 0 END) AS nightVarCm,
                    SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order) AS totalVarCm
                FROM orders o
                CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
                JOIN rider_costs rc ON rc.hour = o.order_hour
                WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1
            """ + orderCityJoin + """
                GROUP BY o.customer_id
            ) p ON p.customer_id = ea.customer_id
            """ + citySql + " GROUP BY ea.experiment_group";

        Object[] fullParams = hasCity(city) ? new Object[]{city, city} : new Object[]{};
        List<Map<String, Object>> rows = jdbc.queryForList(sql, fullParams);

        Map<String, Map<String, Object>> byGroup = new HashMap<>();
        for (Map<String, Object> r : rows) byGroup.put((String) r.get("grp"), r);

        Map<String, Object> t = byGroup.get("free_delivery");
        Map<String, Object> c = byGroup.get("control");
        if (t == null || c == null) {
            return Map.of("error", "Experiment groups not found in database.");
        }

        long nT = toLong(t.get("n"));
        long nC = toLong(c.get("n"));

        BigDecimal totalStoreNightCost = hasCity(city)
            ? jdbc.queryForObject("SELECT COALESCE(SUM(night_cost_inr),0) FROM store_night_costs WHERE city = ?", BigDecimal.class, params)
            : jdbc.queryForObject("SELECT COALESCE(SUM(night_cost_inr),0) FROM store_night_costs", BigDecimal.class);
        double fixedPerUser = (nT + nC) > 0
            ? (totalStoreNightCost == null ? 0.0 : totalStoreNightCost.doubleValue()) / (nT + nC)
            : 0.0;

        double nightOrdersT = toDouble(t.get("sumNightOrders"));
        double nightOrdersC = toDouble(c.get("sumNightOrders"));
        double nightGmvT = toDouble(t.get("sumNightGmv"));
        double nightGmvC = toDouble(c.get("sumNightGmv"));

        double aovNightT = nightOrdersT > 0 ? nightGmvT / nightOrdersT : 0.0;
        double aovNightC = nightOrdersC > 0 ? nightGmvC / nightOrdersC : 0.0;
        Map<String, Object> aovWelch = welchTest(
            "Night AOV (Order-Level, INR)",
            Math.round(nightOrdersT), nightGmvT, toDouble(t.get("sumSqNightOrderGmv")),
            Math.round(nightOrdersC), nightGmvC, toDouble(c.get("sumSqNightOrderGmv")),
            2
        );
        // User-clustered Delta-Method variance for ratio estimator Y_bar / N_bar across assigned users
        double sumSqResT = Math.max(0.0, toDouble(t.get("sumSqNightGmv"))
            - 2.0 * aovNightT * toDouble(t.get("sumProdNightGmvOrders"))
            + aovNightT * aovNightT * toDouble(t.get("sumSqNightOrders")));
        double sumSqResC = Math.max(0.0, toDouble(c.get("sumSqNightGmv"))
            - 2.0 * aovNightC * toDouble(c.get("sumProdNightGmvOrders"))
            + aovNightC * aovNightC * toDouble(c.get("sumSqNightOrders")));
        double varClustT = (nT > 1 && nightOrdersT > 0) ? (nT / (double) (nT - 1)) * sumSqResT / (nightOrdersT * nightOrdersT) : 0.0;
        double varClustC = (nC > 1 && nightOrdersC > 0) ? (nC / (double) (nC - 1)) * sumSqResC / (nightOrdersC * nightOrdersC) : 0.0;
        double clustSeDiff = Math.sqrt(varClustT + varClustC);
        double aovDiff = aovNightT - aovNightC;
        double clustZ = clustSeDiff > 0 ? aovDiff / clustSeDiff : 0.0;
        double clustP = clustSeDiff > 0 ? 2.0 * (1.0 - STANDARD_NORMAL.cumulativeProbability(Math.abs(clustZ))) : 1.0;

        Map<String, Object> nightAovComparison = new LinkedHashMap<>();
        nightAovComparison.put("treatmentAov", round(aovNightT, 2));
        nightAovComparison.put("controlAov", round(aovNightC, 2));
        nightAovComparison.put("diff", aovWelch.get("diff"));
        nightAovComparison.put("liftPct", aovWelch.get("relativeLiftPct"));
        nightAovComparison.put("tStat", aovWelch.get("testStatistic"));
        nightAovComparison.put("degreesOfFreedom", aovWelch.get("degreesOfFreedom"));
        nightAovComparison.put("ci95Low", aovWelch.get("ci95Low"));
        nightAovComparison.put("ci95High", aovWelch.get("ci95High"));
        nightAovComparison.put("pValue", aovWelch.get("pValue"));
        nightAovComparison.put("pValueDisplay", aovWelch.get("pValueDisplay"));
        nightAovComparison.put("significant", aovWelch.get("significant"));
        nightAovComparison.put("clusteredSeDiff", round(clustSeDiff, 4));
        nightAovComparison.put("clusteredCi95Low", round(aovDiff - 1.959964 * clustSeDiff, 2));
        nightAovComparison.put("clusteredCi95High", round(aovDiff + 1.959964 * clustSeDiff, 2));
        nightAovComparison.put("clusteredPValue", round(clustP, 4));

        Map<String, Object> nightOrdersPerUser = welchTest(
            "Night Orders per Assigned User",
            nT, nightOrdersT, toDouble(t.get("sumSqNightOrders")),
            nC, nightOrdersC, toDouble(c.get("sumSqNightOrders")),
            6
        );
        Map<String, Object> totalOrdersPerUser = welchTest(
            "Total Orders per Assigned User",
            nT, toDouble(t.get("sumTotalOrders")), toDouble(t.get("sumSqTotalOrders")),
            nC, toDouble(c.get("sumTotalOrders")), toDouble(c.get("sumSqTotalOrders")),
            4
        );
        Map<String, Object> nightConversion = proportionTest(
            "Night Conversion Rate (%)",
            nT, toLong(t.get("nightConverters")),
            nC, toLong(c.get("nightConverters"))
        );
        Map<String, Object> nightRepeatAllAssigned = proportionTest(
            "Night Repeat Rate (All Assigned Users, %)",
            nT, toLong(t.get("nightRepeaters")),
            nC, toLong(c.get("nightRepeaters"))
        );
        Map<String, Object> nightRepeatAmongBuyers = proportionTest(
            "Night Repeat Rate (Among Night Buyers, %)",
            toLong(t.get("nightConverters")), toLong(t.get("nightRepeaters")),
            toLong(c.get("nightConverters")), toLong(c.get("nightRepeaters"))
        );
        Map<String, Object> nightVarCmPerUser = welchTest(
            "Night Variable Margin per Assigned User (INR)",
            nT, toDouble(t.get("sumNightVarCm")), toDouble(t.get("sumSqNightVarCm")),
            nC, toDouble(c.get("sumNightVarCm")), toDouble(c.get("sumSqNightVarCm")),
            2
        );
        Map<String, Object> totalVarCmPerUser = welchTest(
            "Total Variable Margin per Assigned User (INR)",
            nT, toDouble(t.get("sumTotalVarCm")), toDouble(t.get("sumSqTotalVarCm")),
            nC, toDouble(c.get("sumTotalVarCm")), toDouble(c.get("sumSqTotalVarCm")),
            2
        );

        double nightCmFixedT = (nT > 0 ? toDouble(t.get("sumNightVarCm")) / nT : 0.0) - fixedPerUser;
        double nightCmFixedC = (nC > 0 ? toDouble(c.get("sumNightVarCm")) / nC : 0.0) - fixedPerUser;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("city", hasCity(city) ? city : "ALL");
        out.put("methodology", "Intention-to-Treat (ITT). Denominator includes ALL assigned users in each arm, including non-ordering users. Welch's two-sample t-test for continuous/count metrics; pooled two-proportion z-test for binary rates.");
        out.put("groups", Map.of(
            "free_delivery", buildGroupSummary("free_delivery", nT, t, aovNightT, fixedPerUser, nightCmFixedT),
            "control", buildGroupSummary("control", nC, c, aovNightC, fixedPerUser, nightCmFixedC)
        ));
        out.put("nightOrdersPerUser", nightOrdersPerUser);
        out.put("totalOrdersPerUser", totalOrdersPerUser);
        out.put("nightConversion", nightConversion);
        out.put("nightRepeatAllAssigned", nightRepeatAllAssigned);
        out.put("nightRepeatAmongBuyers", nightRepeatAmongBuyers);
        out.put("nightMarginPerUser", nightVarCmPerUser);
        out.put("totalMarginPerUser", totalVarCmPerUser);
        out.put("nightAovComparison", nightAovComparison);
        out.put("fixedStoreNightCostPerAssignedUser", round(fixedPerUser, 2));
        out.put("metrics", List.of(
            nightOrdersPerUser, nightConversion, totalOrdersPerUser,
            nightRepeatAmongBuyers, nightVarCmPerUser, totalVarCmPerUser
        ));
        out.put("statisticalVsBusinessNote",
            "Statistical significance vs Business significance: Free delivery produces a highly statistically significant order volume lift, " +
            "yet variable contribution margin per assigned user declines sharply because waiving the INR 25 delivery fee exceeds the incremental 22% goods margin on night baskets.");
        out.put("causalCaveat", "Results measure the causal ITT effect of waiving the INR 25 night delivery fee on already-assigned customers during Weeks 9-16 (8 weeks post-launch). External validity beyond these 4 cities, longer-term (>8 week) retention, and competitor reaction cannot be inferred from this experiment alone.");
        return out;
    }

    public List<Map<String, Object>> getCityLevelEffects() {
        return AnalyticsCacheService.cached(analyticsCache, "exp:byCity", "ALL", this::computeCityLevelEffects);
    }

    private List<Map<String, Object>> computeCityLevelEffects() {
        // Single-pass city + arm aggregation avoids 4 sequential scans across orders
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT
                c.city AS city,
                ea.experiment_group AS grp,
                COUNT(*) AS n,
                SUM(CASE WHEN COALESCE(p.nightOrders, 0) > 0 THEN 1 ELSE 0 END) AS nightConverters,
                SUM(COALESCE(p.nightOrders, 0)) AS sumNightOrders,
                SUM(POWER(COALESCE(p.nightOrders, 0), 2)) AS sumSqNightOrders,
                SUM(COALESCE(p.nightVarCm, 0)) AS sumNightVarCm,
                SUM(POWER(COALESCE(p.nightVarCm, 0), 2)) AS sumSqNightVarCm
            FROM experiment_assignments ea
            JOIN customers c ON c.customer_id = ea.customer_id
            LEFT JOIN (
                SELECT
                    o.customer_id,
                    SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightOrders,
                    SUM(CASE WHEN o.is_night = 1
                        THEN (cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order)
                        ELSE 0 END) AS nightVarCm
                FROM orders o
                CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
                JOIN rider_costs rc ON rc.hour = o.order_hour
                WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1
                GROUP BY o.customer_id
            ) p ON p.customer_id = ea.customer_id
            GROUP BY c.city, ea.experiment_group
            ORDER BY c.city
        """);

        Map<String, Map<String, Map<String, Object>>> byCity = new TreeMap<>();
        for (Map<String, Object> r : rows) {
            String city = (String) r.get("city");
            String grp = (String) r.get("grp");
            byCity.computeIfAbsent(city, k -> new HashMap<>()).put(grp, r);
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, Map<String, Object>>> entry : byCity.entrySet()) {
            String city = entry.getKey();
            Map<String, Object> t = entry.getValue().get("free_delivery");
            Map<String, Object> c = entry.getValue().get("control");
            if (t == null || c == null) continue;

            long nT = toLong(t.get("n"));
            long nC = toLong(c.get("n"));
            Map<String, Object> ordersTest = welchTest(
                "Night Orders per Assigned User",
                nT, toDouble(t.get("sumNightOrders")), toDouble(t.get("sumSqNightOrders")),
                nC, toDouble(c.get("sumNightOrders")), toDouble(c.get("sumSqNightOrders")),
                6
            );
            Map<String, Object> convTest = proportionTest(
                "Night Conversion Rate (%)",
                nT, toLong(t.get("nightConverters")),
                nC, toLong(c.get("nightConverters"))
            );
            Map<String, Object> marginTest = welchTest(
                "Night Variable Margin per Assigned User (INR)",
                nT, toDouble(t.get("sumNightVarCm")), toDouble(t.get("sumSqNightVarCm")),
                nC, toDouble(c.get("sumNightVarCm")), toDouble(c.get("sumSqNightVarCm")),
                2
            );

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("city", city);
            row.put("treatmentUsers", nT);
            row.put("controlUsers", nC);
            row.put("treatmentOrdersPerUser", ordersTest.get("treatmentMean"));
            row.put("controlOrdersPerUser", ordersTest.get("controlMean"));
            row.put("absoluteEffect", ordersTest.get("diff"));
            row.put("relativeLiftPct", ordersTest.get("relativeLiftPct"));
            row.put("ci95Low", ordersTest.get("ci95Low"));
            row.put("ci95High", ordersTest.get("ci95High"));
            row.put("pValueDisplay", ordersTest.get("pValueDisplay"));
            row.put("significant", ordersTest.get("significant"));
            row.put("conversionLiftPct", convTest.get("relativeLiftPct"));
            row.put("treatmentMarginPerUser", marginTest.get("treatmentMean"));
            row.put("controlMarginPerUser", marginTest.get("controlMean"));
            row.put("marginDiffPerUser", marginTest.get("diff"));
            out.add(row);
        }
        return out;
    }

    public Map<String, Object> getRandomizationCheck() {
        return AnalyticsCacheService.cached(analyticsCache, "exp:randCheck", "ALL", this::computeRandomizationCheck);
    }

    private Map<String, Object> computeRandomizationCheck() {
        List<Map<String, Object>> counts = jdbc.queryForList("""
            SELECT experiment_group AS grp, COUNT(*) AS n
            FROM experiment_assignments
            GROUP BY experiment_group
        """);
        long nT = 0, nC = 0;
        for (Map<String, Object> r : counts) {
            if ("free_delivery".equals(r.get("grp"))) nT = toLong(r.get("n"));
            else nC = toLong(r.get("n"));
        }
        double total = nT + nC;
        if (total == 0) {
            return Map.of("overallRandomizationValid", false, "message", "No experiment assignments loaded yet.");
        }
        double expected = total / 2.0;
        double chiSqSrm = Math.pow(nT - expected, 2) / expected + Math.pow(nC - expected, 2) / expected;
        double srmPValue = 1.0 - new ChiSquaredDistribution(1).cumulativeProbability(chiSqSrm);

        List<Map<String, Object>> cityBalance = jdbc.queryForList("""
            SELECT
                c.city,
                SUM(CASE WHEN ea.experiment_group = 'free_delivery' THEN 1 ELSE 0 END) AS freeDeliveryCount,
                SUM(CASE WHEN ea.experiment_group = 'control' THEN 1 ELSE 0 END) AS controlCount,
                COUNT(*) AS totalCount,
                ROUND(100.0 * SUM(CASE WHEN ea.experiment_group = 'free_delivery' THEN 1 ELSE 0 END) / COUNT(*), 2) AS treatmentSharePct
            FROM experiment_assignments ea
            JOIN customers c ON c.customer_id = ea.customer_id
            GROUP BY c.city
            ORDER BY c.city
        """);
        double cityChiSq = 0.0;
        double pTreat = nT / total;
        for (Map<String, Object> cb : cityBalance) {
            double rowTotal = toDouble(cb.get("totalCount"));
            double obsT = toDouble(cb.get("freeDeliveryCount"));
            double obsC = toDouble(cb.get("controlCount"));
            double expT = rowTotal * pTreat;
            double expC = rowTotal * (1.0 - pTreat);
            if (expT > 0) cityChiSq += Math.pow(obsT - expT, 2) / expT;
            if (expC > 0) cityChiSq += Math.pow(obsC - expC, 2) / expC;
        }
        double cityPValue = 1.0 - new ChiSquaredDistribution(Math.max(1, cityBalance.size() - 1)).cumulativeProbability(cityChiSq);

        List<Map<String, Object>> preRows = jdbc.queryForList("""
            SELECT
                ea.experiment_group AS grp,
                COUNT(*) AS n,
                SUM(COALESCE(pr.preOrders, 0)) AS sumOrders,
                SUM(POWER(COALESCE(pr.preOrders, 0), 2)) AS sumSqOrders,
                SUM(COALESCE(pr.preGmv, 0)) AS sumGmv,
                SUM(POWER(COALESCE(pr.preGmv, 0), 2)) AS sumSqGmv,
                SUM(CASE WHEN COALESCE(pr.preOrders, 0) > 0 THEN 1 ELSE 0 END) AS activeUsers
            FROM experiment_assignments ea
            LEFT JOIN (
                SELECT customer_id, COUNT(*) AS preOrders, SUM(gmv) AS preGmv
                FROM orders
                WHERE status = 'DELIVERED' AND is_post_launch = 0
                GROUP BY customer_id
            ) pr ON pr.customer_id = ea.customer_id
            GROUP BY ea.experiment_group
        """);
        Map<String, Map<String, Object>> pm = new HashMap<>();
        for (Map<String, Object> r : preRows) pm.put((String) r.get("grp"), r);
        Map<String, Object> pt = pm.getOrDefault("free_delivery", Map.of("n", 0, "sumOrders", 0, "sumSqOrders", 0, "sumGmv", 0, "sumSqGmv", 0, "activeUsers", 0));
        Map<String, Object> pc = pm.getOrDefault("control", Map.of("n", 0, "sumOrders", 0, "sumSqOrders", 0, "sumGmv", 0, "sumSqGmv", 0, "activeUsers", 0));

        Map<String, Object> preOrdersCheck = welchTest(
            "Pre-Launch Orders per Assigned User (Wks 1-8)",
            toLong(pt.get("n")), toDouble(pt.get("sumOrders")), toDouble(pt.get("sumSqOrders")),
            toLong(pc.get("n")), toDouble(pc.get("sumOrders")), toDouble(pc.get("sumSqOrders")),
            4
        );
        Map<String, Object> preGmvCheck = welchTest(
            "Pre-Launch GMV per Assigned User (Wks 1-8, INR)",
            toLong(pt.get("n")), toDouble(pt.get("sumGmv")), toDouble(pt.get("sumSqGmv")),
            toLong(pc.get("n")), toDouble(pc.get("sumGmv")), toDouble(pc.get("sumSqGmv")),
            2
        );
        Map<String, Object> preActiveCheck = proportionTest(
            "Pre-Launch Active User Rate (Wks 1-8, %)",
            toLong(pt.get("n")), toLong(pt.get("activeUsers")),
            toLong(pc.get("n")), toLong(pc.get("activeUsers"))
        );

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("srmCheck", Map.of(
            "freeDeliveryUsers", nT,
            "controlUsers", nC,
            "totalAssignedUsers", nT + nC,
            "treatmentSharePct", round(nT * 100.0 / total, 2),
            "controlSharePct", round(nC * 100.0 / total, 2),
            "chiSquare", round(chiSqSrm, 4),
            "pValue", round(srmPValue, 4),
            "balanced", srmPValue >= 0.05
        ));
        out.put("cityBalance", Map.of(
            "cities", cityBalance,
            "chiSquare", round(cityChiSq, 4),
            "pValue", round(cityPValue, 4),
            "balanced", cityPValue >= 0.05
        ));
        out.put("preTreatmentBalance", List.of(preOrdersCheck, preGmvCheck, preActiveCheck));
        out.put("overallRandomizationValid", srmPValue >= 0.05 && cityPValue >= 0.05
            && (double) preOrdersCheck.get("pValue") >= 0.05
            && (double) preGmvCheck.get("pValue") >= 0.05);
        return out;
    }

    public List<Map<String, Object>> getWeeklyEffect(String city) {
        String key = hasCity(city) ? city.trim() : "ALL";
        return AnalyticsCacheService.cached(analyticsCache, "exp:weekly", key, () -> computeWeeklyEffect(city));
    }

    private List<Map<String, Object>> computeWeeklyEffect(String city) {
        String citySql = hasCity(city) ? " AND o.city = ? " : "";
        String custCitySql = hasCity(city) ? " WHERE c.city = ? " : "";
        Object[] custParam = hasCity(city) ? new Object[]{city} : new Object[]{};

        Map<String, Long> groupSizes = new HashMap<>();
        jdbc.query("SELECT ea.experiment_group AS grp, COUNT(*) AS n FROM experiment_assignments ea JOIN customers c ON c.customer_id = ea.customer_id " + custCitySql + " GROUP BY ea.experiment_group",
            rs -> { groupSizes.put(rs.getString("grp"), rs.getLong("n")); }, custParam);
        long nT = groupSizes.getOrDefault("free_delivery", 1L);
        long nC = groupSizes.getOrDefault("control", 1L);

        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT
                o.week_number AS weekNumber,
                MIN(o.operating_date) AS weekStart,
                MAX(o.operating_date) AS weekEnd,
                SUM(CASE WHEN ea.experiment_group = 'free_delivery' AND o.is_night = 1 THEN 1 ELSE 0 END) AS tNightOrders,
                SUM(CASE WHEN ea.experiment_group = 'control' AND o.is_night = 1 THEN 1 ELSE 0 END) AS cNightOrders,
                SUM(CASE WHEN ea.experiment_group = 'free_delivery' AND o.is_night = 1 THEN o.gmv ELSE 0 END) AS tNightGmv,
                SUM(CASE WHEN ea.experiment_group = 'control' AND o.is_night = 1 THEN o.gmv ELSE 0 END) AS cNightGmv,
                COUNT(DISTINCT CASE WHEN ea.experiment_group = 'free_delivery' AND o.is_night = 1 THEN o.customer_id END) AS tNightUsers,
                COUNT(DISTINCT CASE WHEN ea.experiment_group = 'control' AND o.is_night = 1 THEN o.customer_id END) AS cNightUsers,
                SUM(CASE WHEN ea.experiment_group = 'free_delivery' AND o.is_night = 1
                    THEN (cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order)
                    ELSE 0 END) AS tNightVarCm,
                SUM(CASE WHEN ea.experiment_group = 'control' AND o.is_night = 1
                    THEN (cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order)
                    ELSE 0 END) AS cNightVarCm
            FROM orders o
            JOIN experiment_assignments ea ON ea.customer_id = o.customer_id
            CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
            JOIN rider_costs rc ON rc.hour = o.order_hour
            WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1
        """ + citySql + " GROUP BY o.week_number ORDER BY o.week_number ASC", custParam);

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            double tRate = toDouble(r.get("tNightOrders")) / nT;
            double cRate = toDouble(r.get("cNightOrders")) / nC;
            double lift = cRate > 0 ? (tRate - cRate) / cRate * 100.0 : 0.0;

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("weekNumber", r.get("weekNumber"));
            m.put("weekStart", r.get("weekStart"));
            m.put("weekEnd", r.get("weekEnd"));
            m.put("tNightOrders", toLong(r.get("tNightOrders")));
            m.put("cNightOrders", toLong(r.get("cNightOrders")));
            m.put("tNightOrdersPerUser", round(tRate, 5));
            m.put("cNightOrdersPerUser", round(cRate, 5));
            m.put("liftPct", round(lift, 2));
            m.put("tConversionPct", round(toDouble(r.get("tNightUsers")) * 100.0 / nT, 2));
            m.put("cConversionPct", round(toDouble(r.get("cNightUsers")) * 100.0 / nC, 2));
            m.put("tNightVarMarginPerUser", round(toDouble(r.get("tNightVarCm")) / nT, 2));
            m.put("cNightVarMarginPerUser", round(toDouble(r.get("cNightVarCm")) / nC, 2));
            out.add(m);
        }
        return out;
    }

    private Map<String, Object> buildGroupSummary(String name, long n, Map<String, Object> r, double nightAov, double fixedPerUser, double nightCmFixed) {
        long nightOrders = toLong(r.get("sumNightOrders"));
        long totalOrders = toLong(r.get("sumTotalOrders"));
        long nightConverters = toLong(r.get("nightConverters"));
        long nightRepeaters = toLong(r.get("nightRepeaters"));
        double nightVarCm = toDouble(r.get("sumNightVarCm"));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("group", name);
        m.put("assignedUsers", n);
        m.put("nightConverters", nightConverters);
        m.put("nightConversionRatePct", n > 0 ? round(nightConverters * 100.0 / n, 2) : 0.0);
        m.put("nightOrders", nightOrders);
        m.put("nightOrdersPerAssignedUser", n > 0 ? round((double) nightOrders / n, 6) : 0.0);
        m.put("dayOrders", toLong(r.get("sumDayOrders")));
        m.put("totalOrders", totalOrders);
        m.put("totalOrdersPerAssignedUser", n > 0 ? round((double) totalOrders / n, 4) : 0.0);
        m.put("nightGmv", round(toDouble(r.get("sumNightGmv")), 2));
        m.put("nightAov", round(nightAov, 2));
        m.put("nightRepeaters", nightRepeaters);
        m.put("nightRepeatRateAmongBuyersPct", nightConverters > 0 ? round(nightRepeaters * 100.0 / nightConverters, 2) : 0.0);
        m.put("nightVarMarginTotal", round(nightVarCm, 2));
        m.put("nightVarMarginPerAssignedUser", n > 0 ? round(nightVarCm / n, 2) : 0.0);
        m.put("nightMarginPerAssignedUserInclFixed", round(nightCmFixed, 2));
        m.put("totalVarMarginPerAssignedUser", n > 0 ? round(toDouble(r.get("sumTotalVarCm")) / n, 2) : 0.0);
        m.put("fixedStoreNightCostPerUser", round(fixedPerUser, 2));
        return m;
    }

    static Map<String, Object> welchTest(
        String metric, long nT, double sumT, double sumSqT,
        long nC, double sumC, double sumSqC, int decimals
    ) {
        double meanT = nT > 0 ? sumT / nT : 0.0;
        double meanC = nC > 0 ? sumC / nC : 0.0;
        double varT = nT > 1 ? Math.max(0.0, (sumSqT - (sumT * sumT) / nT) / (nT - 1)) : 0.0;
        double varC = nC > 1 ? Math.max(0.0, (sumSqC - (sumC * sumC) / nC) / (nC - 1)) : 0.0;

        double diff = meanT - meanC;
        double se = (nT > 0 && nC > 0) ? Math.sqrt(varT / nT + varC / nC) : 0.0;
        double tStat = se > 0 ? diff / se : 0.0;
        double dfNum = (nT > 0 && nC > 0) ? Math.pow(varT / nT + varC / nC, 2) : 0.0;
        double dfDen = (nT > 1 ? Math.pow(varT / nT, 2) / (nT - 1) : 0.0) + (nC > 1 ? Math.pow(varC / nC, 2) / (nC - 1) : 0.0);
        double df = dfDen > 0 ? dfNum / dfDen : Math.max(1, nT + nC - 2);

        TDistribution tDist = new TDistribution(df);
        double pValue = se > 0 ? 2.0 * (1.0 - tDist.cumulativeProbability(Math.abs(tStat))) : 1.0;
        double tCrit = tDist.inverseCumulativeProbability(0.975);
        double ciLow = diff - tCrit * se;
        double ciHigh = diff + tCrit * se;
        double pooledSd = Math.sqrt(((nT - 1) * varT + (nC - 1) * varC) / Math.max(1, nT + nC - 2));
        double cohensD = pooledSd > 0 ? diff / pooledSd : 0.0;
        double liftPct = meanC != 0 ? (diff / Math.abs(meanC)) * 100.0 : 0.0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("test", "Welch t-test");
        out.put("treatmentMean", round(meanT, decimals));
        out.put("controlMean", round(meanC, decimals));
        out.put("diff", round(diff, decimals));
        out.put("relativeLiftPct", round(liftPct, 2));
        out.put("ci95Low", round(ciLow, decimals));
        out.put("ci95High", round(ciHigh, decimals));
        out.put("testStatistic", round(tStat, 4));
        out.put("degreesOfFreedom", round(df, 1));
        out.put("pValue", pValue < 0.0001 ? 0.0 : round(pValue, 6));
        out.put("pValueDisplay", pValue < 0.0001 ? "< 0.0001" : String.format("%.4f", pValue));
        out.put("cohensD", round(cohensD, 4));
        out.put("significant", pValue < 0.05);
        return out;
    }

    static Map<String, Object> proportionTest(String metric, long nT, long xT, long nC, long xC) {
        double pT = nT > 0 ? (double) xT / nT : 0.0;
        double pC = nC > 0 ? (double) xC / nC : 0.0;
        double pPool = (nT + nC) > 0 ? (double) (xT + xC) / (nT + nC) : 0.0;
        double sePool = (nT > 0 && nC > 0) ? Math.sqrt(pPool * (1.0 - pPool) * (1.0 / nT + 1.0 / nC)) : 0.0;
        double seUnpool = (nT > 0 && nC > 0) ? Math.sqrt((pT * (1.0 - pT)) / nT + (pC * (1.0 - pC)) / nC) : 0.0;
        double diff = pT - pC;
        double zStat = sePool > 0 ? diff / sePool : 0.0;
        double pValue = sePool > 0 ? 2.0 * (1.0 - STANDARD_NORMAL.cumulativeProbability(Math.abs(zStat))) : 1.0;
        double ciLow = (diff - 1.959964 * seUnpool) * 100.0;
        double ciHigh = (diff + 1.959964 * seUnpool) * 100.0;
        double liftPct = pC > 0 ? ((pT - pC) / pC) * 100.0 : 0.0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("test", "Two-proportion z-test");
        out.put("treatmentMean", round(pT * 100.0, 2));
        out.put("controlMean", round(pC * 100.0, 2));
        out.put("diff", round(diff * 100.0, 2));
        out.put("relativeLiftPct", round(liftPct, 2));
        out.put("ci95Low", round(ciLow, 2));
        out.put("ci95High", round(ciHigh, 2));
        out.put("testStatistic", round(zStat, 4));
        out.put("pValue", pValue < 0.0001 ? 0.0 : round(pValue, 6));
        out.put("pValueDisplay", pValue < 0.0001 ? "< 0.0001" : String.format("%.4f", pValue));
        out.put("cohensD", round(2.0 * (Math.asin(Math.sqrt(pT)) - Math.asin(Math.sqrt(pC))), 4));
        out.put("significant", pValue < 0.05);
        return out;
    }

    private static boolean hasCity(String c) {
        return c != null && !c.isBlank() && !"ALL".equalsIgnoreCase(c.trim());
    }

    private static long toLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Boolean b) return b ? 1L : 0L;
        if (v instanceof Number n) return n.longValue();
        String s = v.toString().trim();
        if ("true".equalsIgnoreCase(s)) return 1L;
        if ("false".equalsIgnoreCase(s)) return 0L;
        return Long.parseLong(s);
    }

    private static double toDouble(Object v) {
        if (v == null) return 0.0;
        if (v instanceof Number n) return n.doubleValue();
        return Double.parseDouble(v.toString());
    }

    private static double round(double v, int scale) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return 0.0;
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }
}
