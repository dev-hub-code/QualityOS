package com.qualityos.subscription.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.HelpArticle;
import com.qualityos.controlcenter.service.KnowledgeBaseService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Any member reads the help articles support publishes for customers, before or instead of asking for help. */
@RestController
@RequestMapping("/api/v1/support/articles")
@Tag(name = "Help articles")
@Validated
class CustomerHelpController {

    private final KnowledgeBaseService knowledgeBase;

    CustomerHelpController(KnowledgeBaseService knowledgeBase) {
        this.knowledgeBase = knowledgeBase;
    }

    @GetMapping
    public ApiResponse<PageResponse<HelpArticle>> articles(
            @RequestParam(required = false) @Size(max = 40) String category,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ApiResponse.ok(knowledgeBase.help(category, search, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<HelpArticle> article(@PathVariable UUID id) {
        return ApiResponse.ok(knowledgeBase.helpArticle(id));
    }
}
