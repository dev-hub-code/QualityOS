package com.qualityos.controlcenter.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.qualityos.controlcenter.dto.AnalyticsDtos.Forecast;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ForecastPoint;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ForecastEngineTest {

    private static final YearMonth JAN = YearMonth.of(2026, 1);

    /** A grouped report's rows from January, one figure a month; null leaves the month out. */
    private static List<List<Object>> rows(Number... figures) {
        List<List<Object>> rows = new ArrayList<>();
        for (int at = 0; at < figures.length; at++) {
            if (figures[at] != null) {
                rows.add(Arrays.asList(JAN.plusMonths(at).toString(), new BigDecimal(figures[at].toString())));
            }
        }
        return rows;
    }

    private static Forecast forecast(List<List<Object>> rows, String fn, YearMonth to, int months, YearMonth current) {
        return ForecastEngine.forecast(rows, fn, JAN, to, months, current);
    }

    @Test
    void aStraightLineCarriesOnExactlyWithNoRangeAndNoMiss() {
        // 10, 12, ... 24: two more each month.
        Forecast forecast = forecast(rows(10, 12, 14, 16, 18, 20, 22, 24), "SUM", YearMonth.of(2026, 8), 3,
                YearMonth.of(2026, 12));
        assertThat(forecast.note()).isNull();
        assertThat(forecast.basedOn()).isEqualTo(8);
        assertThat(forecast.lastMonth()).isEqualTo("2026-08");
        assertThat(forecast.partialMonth()).isNull();
        assertThat(forecast.points()).extracting(ForecastPoint::month).containsExactly("2026-09", "2026-10", "2026-11");
        assertThat(forecast.points()).extracting(ForecastPoint::value)
                .containsExactly(new BigDecimal("26.00"), new BigDecimal("28.00"), new BigDecimal("30.00"));
        assertThat(forecast.points().getFirst().low()).isEqualByComparingTo("26");
        assertThat(forecast.points().getFirst().high()).isEqualByComparingTo("26");
        assertThat(forecast.backtestError()).isEqualByComparingTo("0");
    }

    @Test
    void theRangeIsTheEightyPercentPredictionIntervalWorkedByHand() {
        // x = 0..5, y = 1, 3, 2, 4, 3, 5: slope 0.6286, intercept 1.4286; residuals squared add to
        // 3.0857, so the residual error is sqrt(3.0857 / 4) = 0.8783.
        Forecast forecast = forecast(rows(1, 3, 2, 4, 3, 5), "SUM", YearMonth.of(2026, 6), 1, YearMonth.of(2026, 7));
        ForecastPoint next = forecast.points().getFirst();
        // At x = 6: 1.4286 + 0.6286 * 6 = 5.2. Half-width: 1.533 * 0.8783 * sqrt(1 + 1/6 + 12.25 / 17.5) = 1.840.
        assertThat(next.value()).isEqualByComparingTo("5.20");
        assertThat(next.low()).isEqualByComparingTo("3.36");
        assertThat(next.high()).isEqualByComparingTo("7.04");
        // Fitted on 1, 3, 2 (slope 0.5): 3, 3.5, 4 against 4, 3, 5 is 2.5 off out of 12.
        assertThat(forecast.backtestError()).isEqualByComparingTo("20.8");
    }

    @Test
    void theCurrentMonthIsShownButNotUsed() {
        // A steady 5 a month, and a third of a month so far.
        Forecast forecast = forecast(rows(5, 5, 5, 5, 5, 5, 2), "COUNT", YearMonth.of(2026, 7), 2, YearMonth.of(2026, 7));
        assertThat(forecast.basedOn()).isEqualTo(6);
        assertThat(forecast.partialMonth()).isEqualTo("2026-07");
        assertThat(forecast.points()).extracting(ForecastPoint::month).containsExactly("2026-07", "2026-08");
        assertThat(forecast.points()).extracting(ForecastPoint::value).allMatch(value -> value.compareTo(BigDecimal.valueOf(5)) == 0);
    }

    @Test
    void tooFewCompleteMonthsGiveANoteAndNoFigures() {
        Forecast forecast = forecast(rows(4, 6, 8, 9, 11), "AVG", YearMonth.of(2026, 5), 3, YearMonth.of(2026, 12));
        assertThat(forecast.points()).isEmpty();
        assertThat(forecast.note()).isEqualTo("Not enough history to forecast: 5 of 6 complete months.");
    }

    @Test
    void aMonthWithoutRowsIsZeroForACountButUnknownForAnAverage() {
        Number[] gappy = {3, null, 3, null, 3, null, 3, 3};
        Forecast counted = forecast(rows(gappy), "COUNT", YearMonth.of(2026, 8), 1, YearMonth.of(2026, 12));
        assertThat(counted.basedOn()).isEqualTo(8);
        Forecast averaged = forecast(rows(gappy), "AVG", YearMonth.of(2026, 8), 1, YearMonth.of(2026, 12));
        assertThat(averaged.note()).contains("5 of 6");
        Forecast steady = forecast(rows(3, null, 3, 3, null, 3, 3, 3), "MAX", YearMonth.of(2026, 8), 1,
                YearMonth.of(2026, 12));
        assertThat(steady.points().getFirst().value()).isEqualByComparingTo("3");
    }

    @Test
    void countsAndTotalsNeverGoBelowZero() {
        Forecast falling = forecast(rows(50, 40, 30, 20, 10, 5), "SUM", YearMonth.of(2026, 6), 6, YearMonth.of(2026, 12));
        assertThat(falling.points()).allSatisfy(point -> {
            assertThat(point.value()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
            assertThat(point.low()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        });
        assertThat(falling.points().getLast().value()).isEqualByComparingTo("0");
    }

    @Test
    void noBacktestWhenEveryFigureHeldBackIsZero() {
        assertThat(ForecastEngine.backtest(List.of(new double[] {0, 0}, new double[] {1, 0}, new double[] {2, 0},
                new double[] {3, 0}, new double[] {4, 0}, new double[] {5, 0}), true)).isNull();
    }
}
