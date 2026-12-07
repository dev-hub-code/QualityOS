package com.qualityos.subscription.service;

import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.subscription.dto.CustomerSupportDtos.HelpArticle;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The help articles support publishes for customers. The database answers only published customer articles; nothing
 * else of the knowledge base reaches a member.
 */
@Service
public class CustomerHelp {

    private final JdbcTemplate jdbc;

    CustomerHelp(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResponse<HelpArticle> articles(String category, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<HelpArticle> items = jdbc.query("SELECT * FROM control_center.kb_help_page(?, ?, ?, ?)", (rows, row) -> {
            total.add(rows.getLong("total"));
            return article(rows, null);
        }, category, search, size, (int) Math.min((long) page * size, Integer.MAX_VALUE));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    @Transactional(readOnly = true)
    public HelpArticle article(UUID id) {
        return jdbc.query("SELECT * FROM control_center.kb_help_get(?)", (rows, row) -> article(rows, rows.getString("body")),
                id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Article", id.toString()));
    }

    private static HelpArticle article(ResultSet rows, String body) throws SQLException {
        Timestamp published = rows.getTimestamp("published_at");
        return new HelpArticle(rows.getObject("id", UUID.class), rows.getString("number"), rows.getString("title"),
                rows.getString("summary"), body, rows.getString("category"), rows.getString("category_name"),
                published == null ? null : published.toInstant());
    }
}
