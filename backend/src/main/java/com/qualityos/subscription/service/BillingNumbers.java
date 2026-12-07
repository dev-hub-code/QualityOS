package com.qualityos.subscription.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoice and credit note numbers: one series for the whole platform in each financial year, as GST asks of one seller,
 * unlike the numbers of an organisation's own records, which each organisation counts for itself.
 */
@Service
public class BillingNumbers {

    private final JdbcTemplate jdbc;

    public BillingNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** BILL-2627-000001: the prefix, the financial year April 2026 to March 2027, and the number within it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String prefix) {
        return jdbc.queryForObject("SELECT billing_number(?)", String.class, prefix);
    }
}
