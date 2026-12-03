package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.PromotionDtos.DecideRequest;
import com.qualityos.controlcenter.dto.PromotionDtos.Promotion;
import com.qualityos.controlcenter.dto.PromotionDtos.PromotionDetail;
import com.qualityos.controlcenter.dto.PromotionDtos.StateRequest;
import com.qualityos.controlcenter.dto.PromotionDtos.TermsRequest;
import com.qualityos.controlcenter.dto.PromotionDtos.VersionRequest;
import com.qualityos.controlcenter.service.PromotionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

/** Promotion codes: the Sales Manager writes them, billing makes them live, never their own. */
@RestController
@RequestMapping("/api/v1/control-center/promotions")
@Tag(name = "Control Center promotions")
@Validated
public class PromotionController {

    private final PromotionService promotions;

    PromotionController(PromotionService promotions) {
        this.promotions = promotions;
    }

    @GetMapping
    @PreAuthorize(Require.CC_PROMOTION_READ)
    public ApiResponse<PageResponse<Promotion>> list(
            @RequestParam(required = false) @Pattern(regexp = "DRAFT|IN_REVIEW|LIVE|PAUSED|ENDED") String status,
            @RequestParam(required = false) @Size(max = 100) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(promotions.promotions(status, search == null || search.isBlank() ? null : search.trim(),
                page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.CC_PROMOTION_MANAGE)
    public ApiResponse<PromotionDetail> create(@Valid @RequestBody TermsRequest request) {
        return ApiResponse.ok(promotions.create(request));
    }

    @GetMapping("/{id}")
    @PreAuthorize(Require.CC_PROMOTION_READ)
    public ApiResponse<PromotionDetail> get(@PathVariable UUID id) {
        return ApiResponse.ok(promotions.promotion(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize(Require.CC_PROMOTION_MANAGE)
    public ApiResponse<PromotionDetail> save(@PathVariable UUID id, @Valid @RequestBody TermsRequest request) {
        return ApiResponse.ok(promotions.save(id, request));
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize(Require.CC_PROMOTION_MANAGE)
    public ApiResponse<PromotionDetail> submit(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(promotions.submit(id, request.version()));
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    public ApiResponse<PromotionDetail> decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest request) {
        return ApiResponse.ok(promotions.decide(id, request));
    }

    @PostMapping("/{id}/state")
    @PreAuthorize(Require.CC_PROMOTION_STATE)
    public ApiResponse<PromotionDetail> state(@PathVariable UUID id, @Valid @RequestBody StateRequest request) {
        return ApiResponse.ok(promotions.state(id, request));
    }
}
