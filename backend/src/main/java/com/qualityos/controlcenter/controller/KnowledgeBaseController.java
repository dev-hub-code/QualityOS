package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.Article;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.ArticleDetail;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.CareRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.DecideRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.Discarded;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.DraftRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.LinkRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.RetireRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.TicketArticle;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.VersionRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.WriteRequest;
import com.qualityos.controlcenter.service.KnowledgeBaseService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The knowledge base: support writes, a publisher publishes what someone else wrote, and articles help with tickets. */
@RestController
@RequestMapping("/api/v1/control-center/knowledge-base")
@Tag(name = "Control Center knowledge base")
@Validated
class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBase;

    KnowledgeBaseController(KnowledgeBaseService knowledgeBase) {
        this.knowledgeBase = knowledgeBase;
    }

    @GetMapping
    @PreAuthorize(Require.CC_KB_READ)
    public ApiResponse<PageResponse<Article>> articles(
            @RequestParam(defaultValue = "PUBLISHED") @Pattern(regexp = "PUBLISHED|WORKING|REVIEW|DUE|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "INTERNAL|CUSTOMER") String audience,
            @RequestParam(required = false) @Size(max = 40) String category,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(knowledgeBase.articles(view, audience, category, search, page, size));
    }

    @PostMapping
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ArticleDetail> create(@Valid @RequestBody WriteRequest request) {
        return ApiResponse.ok(knowledgeBase.create(request));
    }

    @GetMapping("/{id}")
    @PreAuthorize(Require.CC_KB_READ)
    public ApiResponse<ArticleDetail> article(@PathVariable UUID id) {
        return ApiResponse.ok(knowledgeBase.article(id));
    }

    @PutMapping("/{id}/draft")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<ArticleDetail> saveDraft(@PathVariable UUID id, @Valid @RequestBody DraftRequest request) {
        return ApiResponse.ok(knowledgeBase.saveDraft(id, request));
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<ArticleDetail> submit(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(knowledgeBase.submit(id, request.version()));
    }

    @PostMapping("/{id}/discard")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<Discarded> discard(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(knowledgeBase.discard(id, request.version()));
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize(Require.CC_KB_PUBLISH)
    public ApiResponse<ArticleDetail> decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest request) {
        return ApiResponse.ok(knowledgeBase.decide(id, request));
    }

    @PutMapping("/{id}/care")
    @PreAuthorize(Require.CC_KB_PUBLISH)
    public ApiResponse<ArticleDetail> care(@PathVariable UUID id, @Valid @RequestBody CareRequest request) {
        return ApiResponse.ok(knowledgeBase.care(id, request));
    }

    /** Its owner, or whoever publishes articles: the database decides. */
    @PostMapping("/{id}/reviewed")
    @PreAuthorize(Require.CC_KB_READ)
    public ApiResponse<ArticleDetail> reviewed(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(knowledgeBase.reviewed(id, request.version()));
    }

    @PostMapping("/{id}/retire")
    @PreAuthorize(Require.CC_KB_PUBLISH)
    public ApiResponse<ArticleDetail> retire(@PathVariable UUID id, @Valid @RequestBody RetireRequest request) {
        return ApiResponse.ok(knowledgeBase.retire(id, request.version(), request.note()));
    }

    @GetMapping("/tickets/{ticketId}")
    @PreAuthorize(Require.CC_KB_READ)
    public ApiResponse<List<TicketArticle>> forTicket(@PathVariable UUID ticketId) {
        return ApiResponse.ok(knowledgeBase.forTicket(ticketId));
    }

    @PutMapping("/tickets/{ticketId}/articles/{articleId}")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<List<TicketArticle>> link(@PathVariable UUID ticketId, @PathVariable UUID articleId,
            @Valid @RequestBody LinkRequest request) {
        return ApiResponse.ok(knowledgeBase.link(ticketId, articleId, request.linked()));
    }
}
