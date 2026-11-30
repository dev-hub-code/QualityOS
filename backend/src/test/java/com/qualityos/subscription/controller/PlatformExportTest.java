package com.qualityos.subscription.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.qualityos.subscription.dto.SubscriptionDtos.PlatformAnalytics;
import com.qualityos.subscription.dto.SubscriptionDtos.PlatformInvoice;
import com.qualityos.subscription.dto.SubscriptionDtos.RevenueByPlan;
import com.qualityos.subscription.service.PlatformInsights;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlatformExportTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Mock
    private PlatformInsights insights;

    @InjectMocks
    private PlatformController controller;

    /** As the figures arrive: parsed from JSON through doubles, so 118.00 is 118.0 and a crore may be 1.0E+7. */
    private static BigDecimal parsed(String value) {
        return new BigDecimal(String.valueOf(Double.parseDouble(value)));
    }

    private String[] analytics(String net, BigDecimal rate) {
        when(insights.exportAnalytics(DAY, DAY)).thenReturn(new PlatformAnalytics(DAY, DAY, parsed("10000000"),
                parsed("123456789.5"), parsed("0"), 1, 2, 3, 4, 5, parsed("15.7"), 6, parsed("100"), parsed("5999"),
                null, null, List.of(new RevenueByPlan("=Growth", parsed("7000"))), List.of(), parsed("0.1"),
                parsed("7078.82"), parsed("118"), parsed(net), rate, List.of()));
        return controller.exportAnalytics(DAY, DAY).getBody().split("\n");
    }

    @Test
    void amountsAreToThePaisaAndNeverInScientificNotation() {
        assertThat(analytics("6960.82", parsed("50"))).containsExactly("Metric,Value",
                "\"From\",\"2026-12-01\"", "\"To\",\"2026-12-01\"",
                "\"MRR (INR)\",\"10000000.00\"", "\"ARR (INR)\",\"123456789.50\"", "\"Opening MRR (INR)\",\"0.00\"",
                "\"New customers\",\"3\"", "\"Registered\",\"4\"", "\"Trial conversion %\",\"15.7\"",
                "\"Lost customers\",\"6\"", "\"Customer churn %\",\"100.0\"", "\"Revenue lost (INR)\",\"5999.00\"",
                "\"Revenue churn %\",\"\"", "\"Average revenue per organisation (INR)\",\"\"",
                "\"Outstanding (INR)\",\"0.10\"", "\"Gross collected, with GST (INR)\",\"7078.82\"",
                "\"Refunded, with GST (INR)\",\"118.00\"", "\"Net collected, with GST (INR)\",\"6960.82\"",
                "\"Collection rate %\",\"50.0\"", "\"MRR: =Growth\",\"7000.00\"");
    }

    @Test
    void aNegativeAmountStaysANumber() {
        assertThat(analytics("-118", null)).contains("\"Net collected, with GST (INR)\",\"-118.00\"",
                "\"Collection rate %\",\"\"");
    }

    @Test
    void invoiceAmountsFollowTheSameRuleAndNamesAreStillNeutralised() {
        when(insights.exportInvoices(any())).thenReturn(List.of(new PlatformInvoice(UUID.randomUUID(),
                UUID.randomUUID(), "-Acme \"A\"", "BILL-1", "+Growth", "MONTHLY", Instant.EPOCH, Instant.EPOCH,
                new BigDecimal("1E+7"), new BigDecimal("180"), new BigDecimal("1180.005"), BigDecimal.ZERO,
                new BigDecimal("-20"), "PAID", DAY, DAY.plusDays(7))));
        assertThat(controller.exportInvoices(null, null, false, null, null, null, null).getBody().split("\n")[1])
                .isEqualTo("\"BILL-1\",\"'-Acme \"\"A\"\"\",\"'+Growth\",\"10000000.00\",\"180.00\",\"1180.01\","
                        + "\"0.00\",\"-20.00\",\"PAID\",\"2026-12-01\",\"2026-12-08\"");
    }
}
