package com.antshorttv.auth;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.authsession.AuthSessionCookieService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final AuthService authService;
    private final AuthSessionCookieService cookieService;

    public AuthController(AuthService authService, AuthSessionCookieService cookieService) {
        this.authService = authService;
        this.cookieService = cookieService;
    }

    @PostMapping("/auth/verification-code/register")
    public ApiResponse<Void> sendRegistrationVerificationCode(
        @Valid @RequestBody SendVerificationCodeRequest request
    ) {
        authService.sendRegistrationVerificationCode(request.mobile());
        return ApiResponse.ok();
    }

    @PostMapping("/auth/register")
    public ApiResponse<AuthSessionResponse> register(
        @Valid @RequestBody RegisterRequest request,
        HttpServletRequest servletRequest,
        HttpServletResponse servletResponse
    ) {
        AuthResult result = authService.register(request, servletRequest);
        cookieService.write(servletResponse, result.issuedSession());
        return ApiResponse.success(result.response());
    }

    @PostMapping("/auth/login")
    public ApiResponse<AuthSessionResponse> login(
        @Valid @RequestBody LoginByMobileRequest request,
        HttpServletRequest servletRequest,
        HttpServletResponse servletResponse
    ) {
        AuthResult result = authService.login(request, servletRequest);
        cookieService.write(servletResponse, result.issuedSession());
        return ApiResponse.success(result.response());
    }

    public record Nickname(@NotBlank @Size(max = 64) String nickname) {}

    @PutMapping("/auth/nickname")
    public ApiResponse<Nickname> updateNickname(
        @Valid @RequestBody Nickname request, HttpServletRequest servletRequest
    ) {
        String nickname = request.nickname().strip();
        authService.updateNickname(nickname, servletRequest);
        return ApiResponse.success(new Nickname(nickname));
    }

    @PostMapping("/auth/logout")
    public ApiResponse<Void> logout(HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        authService.logout(servletRequest);
        cookieService.clear(servletResponse);
        return ApiResponse.ok();
    }

}
