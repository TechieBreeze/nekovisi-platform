package com.contesthelper.controller;

import com.contesthelper.config.AuthSessionFilter;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.User;
import com.contesthelper.repository.UserRepository;
import com.contesthelper.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 登录 / 登出 / 当前用户 — 会话 + httpOnly cookie 鉴权。
 *
 * <p>接口契约（前端并行开发中，路径/字段勿改）：
 * <ul>
 *   <li>POST /api/auth/login  {username,password} → 200 {id,username,role} + 会话 cookie；失败 401 {detail:"用户名或密码错误"}</li>
 *   <li>POST /api/auth/logout 使会话失效（未登录由 AuthSessionFilter 拦 401，登录态返回 200）</li>
 *   <li>GET  /api/auth/me     → 200 {id,username,role}；未登录由 AuthSessionFilter 拦 401</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;

    public AuthController(AuthService authService, UserRepository userRepository) {
        this.authService = authService;
        this.userRepository = userRepository;
    }

    /** 登录请求体 */
    public record LoginRequest(@NotBlank String username, @NotBlank @Size(max = 72) String password) {
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        User user = authService.authenticate(body.username(), body.password());
        HttpSession session = request.getSession(true);
        request.changeSessionId(); // 防会话固定（审查 B1）：登录成功后更换会话 id
        session.setAttribute(AuthSessionFilter.SESSION_USER_ID, user.getId());
        // Round 11 / R11-A-001：session 同时存角色，供 AdminOnlyFilter 拦截非 ADMIN 请求
        session.setAttribute(AuthSessionFilter.SESSION_USER_ROLE, user.getRole().name());
        return userInfo(user);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.ok().build();
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object userId = session == null ? null : session.getAttribute(AuthSessionFilter.SESSION_USER_ID);
        User user = userId == null ? null : userRepository.findById((Long) userId).orElse(null);
        if (user == null) {
            throw new ApiException(401, "未登录");
        }
        return userInfo(user);
    }

    private Map<String, Object> userInfo(User user) {
        return Map.of(
                "id", user.getId(),
                "username", user.getUsername(),
                "role", user.getRole().name());
    }
}
