package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.User;
import com.contesthelper.repository.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 认证服务 — 校验用户名/密码（BCrypt），返回登录用户。
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository, BCryptPasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * 校验凭证。成功返回用户，失败抛 401 {@code {"detail":"用户名或密码错误"}}。
     * 用户不存在与密码错误返回同一语义，避免枚举用户。
     */
    public User authenticate(String username, String password) {
        User user = username == null ? null : userRepository.findByUsername(username).orElse(null);
        if (user == null || password == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new ApiException(401, "用户名或密码错误");
        }
        return user;
    }
}
