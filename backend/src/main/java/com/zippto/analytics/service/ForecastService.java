package com.zippto.analytics.service;

import org.apache.commons.math3.stat.regression.SimpleRegression;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/**
 * 4-week (28-day) night demand forecast using OLS linear trend + day-of-week seasonality
 * estimated directly from actual post-launch night orders (Weeks 9-16).
 * Clearly labeled as FORECAST to separate from observed actuals.
 */
@Service
public class ForecastService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public ForecastService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> forecastNightDemand(String city) {
        String key = (city == null || city.isBlank()) ? "ALL" : city.trim();
        return AnalyticsCacheService.cached(analyticsCache, "forecast:night", key, () -> computeForecastNightDemand(city));
    }

    private Map<String, Object> computeForecastNightDemand(String city) {
        boolean filterCity = city != null && !city.isBlank() && !"ALL".equalsIgnoreCase(city);
        String sql = """
            SELECT operating_date AS dt, COUNT(*) AS orders, ROUND(SUM(gmv), 2) AS gmv
            FROM orders
            WHERE status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1
        """ + (filterCity ? " AND city = ? " : "") + """
            GROUP BY operating_date
            ORDER BY operating_date ASC
        """;

        List<Map<String, Object>> actuals = filterCity
            ? jdbc.queryForList(sql, city)
            : jdbc.queryForList(sql);

        if (actuals.size() < 7) {
            return Map.of("error", "Insufficient historical night order days to build a forecast.");
        }

        SimpleRegression reg = new SimpleRegression(true);
        double[] yVals = new double[actuals.size()];
        LocalDate[] dates = new LocalDate[actuals.size()];
        for (int i = 0; i < actuals.size(); i++) {
            LocalDate d = ((Date) actuals.get(i).get("dt")).toLocalDate();
            double y = OrderAnalyticsService.toLong(actuals.get(i).get("orders"));
            dates[i] = d;
            yVals[i] = y;
            reg.addData(i, y);
        }

        // Day-of-week multiplicative seasonality factors
        Map<DayOfWeek, List<Double>> dowRatios = new EnumMap<>(DayOfWeek.class);
        for (int i = 0; i < actuals.size(); i++) {
            double trend = Math.max(1.0, reg.predict(i));
            dowRatios.computeIfAbsent(dates[i].getDayOfWeek(), k -> new ArrayList<>()).add(yVals[i] / trend);
        }
        Map<DayOfWeek, Double> dowFactor = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek dow : DayOfWeek.values()) {
            List<Double> rs = dowRatios.getOrDefault(dow, List.of(1.0));
            dowFactor.put(dow, rs.stream().mapToDouble(Double::doubleValue).average().orElse(1.0));
        }

        // Residual std dev for 95% prediction interval
        double ssRes = 0.0;
        for (int i = 0; i < actuals.size(); i++) {
            double pred = Math.max(0.0, reg.predict(i)) * dowFactor.get(dates[i].getDayOfWeek());
            ssRes += Math.pow(yVals[i] - pred, 2);
        }
        double residSd = Math.sqrt(ssRes / Math.max(1, actuals.size() - 2));

        // Average GMV per night order for revenue projection
        double avgGmv = actuals.stream().mapToDouble(r -> OrderAnalyticsService.toBd(r.get("gmv")).doubleValue()).sum()
            / Math.max(1.0, Arrays.stream(yVals).sum());

        List<Map<String, Object>> series = new ArrayList<>();
        for (int i = 0; i < actuals.size(); i++) {
            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("date", dates[i].toString());
            pt.put("type", "ACTUAL");
            pt.put("actualOrders", (long) yVals[i]);
            pt.put("forecastOrders", null);
            pt.put("lower95", null);
            pt.put("upper95", null);
            pt.put("gmv", OrderAnalyticsService.toBd(actuals.get(i).get("gmv")));
            series.add(pt);
        }

        LocalDate lastDate = dates[dates.length - 1];
        long totalForecastOrders = 0;
        List<Map<String, Object>> weeklySummary = new ArrayList<>();
        for (int h = 1; h <= 28; h++) {
            LocalDate fd = lastDate.plusDays(h);
            int x = actuals.size() - 1 + h;
            double point = Math.max(0.0, reg.predict(x) * dowFactor.get(fd.getDayOfWeek()));
            double margin = 1.96 * residSd * Math.sqrt(1.0 + 1.0 / actuals.size());
            long pLong = Math.round(point);
            totalForecastOrders += pLong;

            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("date", fd.toString());
            pt.put("type", "FORECAST");
            pt.put("actualOrders", null);
            pt.put("forecastOrders", pLong);
            pt.put("lower95", Math.max(0L, Math.round(point - margin)));
            pt.put("upper95", Math.round(point + margin));
            pt.put("projectedGmv", round2(point * avgGmv));
            series.add(pt);
        }

        for (int w = 0; w < 4; w++) {
            int startIdx = actuals.size() + w * 7;
            long sum = 0, lo = 0, hi = 0;
            for (int k = 0; k < 7; k++) {
                Map<String, Object> pt = series.get(startIdx + k);
                sum += (long) pt.get("forecastOrders");
                lo += (long) pt.get("lower95");
                hi += (long) pt.get("upper95");
            }
            weeklySummary.add(Map.of(
                "week", 17 + w,
                "label", "Week " + (17 + w) + " (Forecast)",
                "forecastOrders", sum,
                "lower95", lo,
                "upper95", hi,
                "projectedGmv", round2(sum * avgGmv)
            ));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", "FORECAST (OLS Trend + Day-of-Week Seasonality; NOT OBSERVED ACTUALS)");
        out.put("city", filterCity ? city : "ALL");
        out.put("horizonDays", 28);
        out.put("dailyTrendSlope", round2(reg.getSlope()));
        out.put("rSquared", BigDecimal.valueOf(Double.isNaN(reg.getRSquare()) ? 0.0 : reg.getRSquare()).setScale(4, RoundingMode.HALF_UP));
        out.put("residualStdDev", round2(residSd));
        out.put("totalForecastOrdersNext4Weeks", totalForecastOrders);
        out.put("totalProjectedGmvNext4Weeks", round2(totalForecastOrders * avgGmv));
        out.put("weeklySummary", weeklySummary);
        out.put("dailySeries", series);
        return out;
    }

    private static BigDecimal round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
}
