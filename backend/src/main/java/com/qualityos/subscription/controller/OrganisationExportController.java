package com.qualityos.subscription.controller;

import com.qualityos.common.security.Permissions;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.subscription.service.OrganisationData;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** An organisation's own copy of everything it holds. */
@RestController
@RequestMapping("/api/v1/organizations")
class OrganisationExportController {

    private final OrganisationData data;

    OrganisationExportController(OrganisationData data) {
        this.data = data;
    }

    /** A ZIP, for those who manage the organisation. Recorded in its audit log. */
    @GetMapping("/current/export")
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_MANAGE + "')")
    public void export(HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qualityos-export.zip\"");
        data.exportOwn(TenantContext.getCurrentTenantId(), response.getOutputStream());
    }
}
