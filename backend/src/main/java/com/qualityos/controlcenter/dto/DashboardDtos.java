package com.qualityos.controlcenter.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The Control Center's first page. A part is null when the reader may not read what it counts everywhere, so nothing
 * is shown as zero that is really unknown.
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    public record Overview(Customers customers, Billing billing, Support support, People people,
            Organisation organisation, Access access, Security security) {
    }

    public record Customers(long organisations, long active, long trials, long grace, long readOnly) {
    }

    public record Billing(long unpaidInvoices, BigDecimal unpaid, long overdueInvoices) {
    }

    public record Support(long open, long inProgress, long waitingForCustomer) {
    }

    public record People(long employees, long onProbation, long onLeave, long onNotice, long unplaced,
            long joinedThisMonth, long leftThisMonth, List<DepartmentCount> departments) {
    }

    public record DepartmentCount(UUID id, String name, long count) {
    }

    public record Organisation(long departments, long departmentsWithoutHead, long teams, long teamsWithoutLead) {
    }

    public record Access(long roles, long inactiveRoles, long unusedRoles, long permissions) {
    }

    public record Security(long operators, long withoutAuthenticator, long openInvitations, long changesThisWeek) {
    }
}
