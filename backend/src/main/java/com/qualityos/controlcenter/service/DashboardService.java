package com.qualityos.controlcenter.service;

import com.qualityos.controlcenter.dto.DashboardDtos.Overview;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The figures come from the database, which leaves out whatever the reader may not see. */
@Service
public class DashboardService {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    DashboardService(JdbcTemplate jdbc, JsonMapper json, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setReadOnly(true);
    }

    public Overview overview() {
        String figures = tx.execute(status ->
                jdbc.queryForObject("SELECT control_center.overview()::text", String.class));
        return json.readValue(figures, Overview.class);
    }
}
