package com.qualityos.controlcenter.service;

import com.qualityos.controlcenter.dto.AnalyticsDtos.Forecast;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ForecastPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A straight-line trend through a report's monthly figures, carried on for a few months with the range a figure falls
 * in four times out of five. Only complete months are used: the current one is shown but would pull the line down.
 * Nothing here reaches the database.
 */
final class ForecastEngine {

    static final String METHOD = "LINEAR_TREND";
    /** Fewer complete months than this, and a line through them says little. */
    static final int MIN_MONTHS = 6;
    /** The months held back to see how the method would have done. */
    static final int BACKTEST_MONTHS = 3;
    /** Student's t at 90%, for 1 to 30 degrees of freedom: an 80% range on both sides. */
    private static final double[] T80 = {3.078, 1.886, 1.638, 1.533, 1.476, 1.440, 1.415, 1.397, 1.383, 1.372, 1.363,
        1.356, 1.350, 1.345, 1.341, 1.337, 1.333, 1.330, 1.328, 1.325, 1.323, 1.321, 1.319, 1.318, 1.316, 1.315, 1.314,
        1.313, 1.311, 1.310};
    private static final double T80_LARGE = 1.282;

    private ForecastEngine() {
    }

    /**
     * @param rows    a grouped report's rows: the month as YYYY-MM, and its figure (or none)
     * @param fn      the report's measure; a month without rows is 0 for a count or a total, and unknown otherwise
     * @param from    the report's first month
     * @param to      the report's last month
     * @param months  how many months to forecast
     * @param current this month, which is not yet complete
     */
    static Forecast forecast(List<List<Object>> rows, String fn, YearMonth from, YearMonth to, int months,
            YearMonth current) {
        boolean zeroWhenNone = "COUNT".equals(fn) || "SUM".equals(fn);
        YearMonth last = to.isBefore(current) ? to : current.minusMonths(1);
        String partial = !current.isBefore(from) && !current.isAfter(to) ? current.toString() : null;
        Map<String, BigDecimal> figures = new HashMap<>();
        for (List<Object> row : rows) {
            if (row.getFirst() != null && row.get(1) != null) {
                figures.put(row.getFirst().toString(), ReportEngine.number(row.get(1)));
            }
        }
        List<double[]> points = new ArrayList<>();
        int index = 0;
        for (YearMonth month = from; !month.isAfter(last); month = month.plusMonths(1), index++) {
            BigDecimal figure = figures.get(month.toString());
            if (figure != null) {
                points.add(new double[] {index, figure.doubleValue()});
            } else if (zeroWhenNone) {
                points.add(new double[] {index, 0});
            }
        }
        String first = last.isBefore(from) ? null : from.toString();
        String lastText = last.isBefore(from) ? null : last.toString();
        if (points.size() < MIN_MONTHS) {
            return new Forecast(METHOD, months, points.size(), first, lastText, List.of(), null, partial,
                    "Not enough history to forecast: " + points.size() + " of " + MIN_MONTHS + " complete months.");
        }
        Line line = Line.fit(points);
        int lastIndex = index - 1;
        List<ForecastPoint> ahead = new ArrayList<>();
        for (int step = 1; step <= months; step++) {
            double x = lastIndex + step;
            double value = line.at(x);
            double half = line.halfRange(x);
            ahead.add(new ForecastPoint(last.plusMonths(step).toString(), round(value, zeroWhenNone),
                    round(value - half, zeroWhenNone), round(value + half, zeroWhenNone)));
        }
        return new Forecast(METHOD, months, points.size(), first, lastText, ahead, backtest(points, zeroWhenNone),
                partial, null);
    }

    /**
     * Fits the line without the last three known months and compares what it says for them with what happened: the
     * total of the misses as a share of the total of the figures, in percent. None when the figures are all 0.
     */
    static BigDecimal backtest(List<double[]> points, boolean zeroWhenNone) {
        int fitted = points.size() - BACKTEST_MONTHS;
        if (fitted < 2) {
            return null;
        }
        Line line = Line.fit(points.subList(0, fitted));
        double missed = 0;
        double actual = 0;
        for (double[] point : points.subList(fitted, points.size())) {
            double predicted = line.at(point[0]);
            if (zeroWhenNone) {
                predicted = Math.max(0, predicted);
            }
            missed += Math.abs(point[1] - predicted);
            actual += Math.abs(point[1]);
        }
        return actual == 0 ? null : BigDecimal.valueOf(missed * 100 / actual).setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal round(double value, boolean notBelowZero) {
        return BigDecimal.valueOf(notBelowZero ? Math.max(0, value) : value).setScale(2, RoundingMode.HALF_UP);
    }

    /** Least squares through (month index, figure), with what a prediction interval needs. */
    record Line(double intercept, double slope, int n, double meanX, double sumSquaresX, double residualError) {

        static Line fit(List<double[]> points) {
            int n = points.size();
            double meanX = points.stream().mapToDouble(point -> point[0]).average().orElse(0);
            double meanY = points.stream().mapToDouble(point -> point[1]).average().orElse(0);
            double sxx = 0;
            double sxy = 0;
            for (double[] point : points) {
                sxx += (point[0] - meanX) * (point[0] - meanX);
                sxy += (point[0] - meanX) * (point[1] - meanY);
            }
            double slope = sxx == 0 ? 0 : sxy / sxx;
            double intercept = meanY - slope * meanX;
            double squares = 0;
            for (double[] point : points) {
                double off = point[1] - (intercept + slope * point[0]);
                squares += off * off;
            }
            double error = n > 2 ? Math.sqrt(squares / (n - 2)) : 0;
            return new Line(intercept, slope, n, meanX, sxx, error);
        }

        double at(double x) {
            return intercept + slope * x;
        }

        /** Half the width of the 80% prediction interval at x. */
        double halfRange(double x) {
            if (n <= 2) {
                return 0;
            }
            int freedom = n - 2;
            double t = freedom <= T80.length ? T80[freedom - 1] : T80_LARGE;
            double spread = sumSquaresX == 0 ? 0 : (x - meanX) * (x - meanX) / sumSquaresX;
            return t * residualError * Math.sqrt(1 + 1.0 / n + spread);
        }
    }
}
