package com.qualityos.identity.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.identity.dto.AuthDtos.ConfirmSecondFactorRequest;
import com.qualityos.identity.dto.AuthDtos.PasswordConfirmation;
import com.qualityos.identity.dto.AuthDtos.RecoveryCodes;
import com.qualityos.identity.dto.AuthDtos.SecondFactorEnrolment;
import com.qualityos.identity.dto.AuthDtos.SecondFactorProof;
import com.qualityos.identity.dto.AuthDtos.SecondFactorState;
import com.qualityos.identity.service.AuthService;
import com.qualityos.identity.service.SecondFactor;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A user's own authenticator app, which is their choice. Once it is on, signing in asks for its code. */
@RestController
@RequestMapping("/api/v1/auth/second-factor")
@Tag(name = "Authentication")
public class SecondFactorController {

    private final SecondFactor secondFactor;
    private final AuthService auth;

    SecondFactorController(SecondFactor secondFactor, AuthService auth) {
        this.secondFactor = secondFactor;
        this.auth = auth;
    }

    @GetMapping
    public ApiResponse<SecondFactorState> state() {
        return ApiResponse.ok(secondFactor.state());
    }

    /** Takes the password, so that a session left open cannot be used to lock its owner out. */
    @PostMapping("/enrolment")
    public ApiResponse<SecondFactorEnrolment> begin(@Valid @RequestBody PasswordConfirmation request) {
        auth.confirmPassword(request.password());
        return ApiResponse.ok(secondFactor.begin());
    }

    @PostMapping("/enrolment/confirm")
    public ApiResponse<RecoveryCodes> confirm(@Valid @RequestBody ConfirmSecondFactorRequest request) {
        return ApiResponse.ok(new RecoveryCodes(secondFactor.confirm(request.code())));
    }

    @PostMapping("/recovery-codes")
    public ApiResponse<RecoveryCodes> replaceRecoveryCodes(@Valid @RequestBody SecondFactorProof request) {
        auth.confirmPasswordAndCode(request.password(), request.code());
        return ApiResponse.ok(new RecoveryCodes(secondFactor.replaceRecoveryCodes()));
    }

    @PostMapping("/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@Valid @RequestBody SecondFactorProof request) {
        auth.confirmPasswordAndCode(request.password(), request.code());
        secondFactor.disable();
    }
}
