package com.contesthelper.controller;

import com.contesthelper.config.AuthSessionFilter;
import com.contesthelper.exception.GlobalExceptionHandler;
import com.contesthelper.model.Role;
import com.contesthelper.model.User;
import com.contesthelper.repository.UserRepository;
import com.contesthelper.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 登录 + 会话鉴权验收测试（验收标准 A）。
 *
 * <p>覆盖：登录成功、密码错误 401、未登录访问受保护接口 401、登出后 401、/api/auth/me、
 * 以及 /api/health 免登录。独立装配 MockMvc（过滤器 + 控制器 + 全局异常处理），
 * 不依赖 Spring 上下文与数据库，与仓库既有纯 JUnit 单测风格一致。
 */
class AuthFlowTest {

    private static final String RAW_PASSWORD = "secret123";

    private MockMvc mockMvc;
    private UserRepository userRepository;
    private User admin;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        admin = User.builder()
                .id(1L)
                .username("admin")
                .password(encoder.encode(RAW_PASSWORD))
                .role(Role.ADMIN)
                .build();
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        when(userRepository.findById(1L)).thenReturn(Optional.of(admin));
        // 未 stub 的用户名：Mockito 对 Optional 返回值默认返回 Optional.empty()（用户不存在路径）

        AuthController controller = new AuthController(new AuthService(userRepository, encoder), userRepository);
        mockMvc = MockMvcBuilders.standaloneSetup(controller, new HealthController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new AuthSessionFilter())
                .build();
    }

    private static String loginBody(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    @DisplayName("登录成功：200 + {id,username,role} + 会话写入 userId")
    void loginSuccess() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", RAW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertEquals(1L, session.getAttribute(AuthSessionFilter.SESSION_USER_ID));
    }

    @Test
    @DisplayName("密码错误：401 {detail:用户名或密码错误}")
    void loginWrongPassword() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("用户名或密码错误"));
    }

    @Test
    @DisplayName("用户名不存在：401 {detail:用户名或密码错误}（与密码错误同语义，防枚举）")
    void loginUnknownUser() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("nobody", "whatever")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("用户名或密码错误"));
    }

    @Test
    @DisplayName("未登录访问受保护接口 /api/tools：401 {detail:未登录}")
    void protectedEndpointRequiresLogin() throws Exception {
        mockMvc.perform(get("/api/tools"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("未登录"));
    }

    @Test
    @DisplayName("/api/auth/me 未登录：401 {detail:未登录}")
    void meUnauthenticated() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("未登录"));
    }

    @Test
    @DisplayName("/api/auth/me 登录后：200 {id,username,role}")
    void meAfterLogin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/api/auth/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", RAW_PASSWORD)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    @DisplayName("登出后访问受保护接口：401（会话已失效）")
    void logoutThenProtectedReturns401() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/api/auth/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", RAW_PASSWORD)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/tools").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("未登录"));

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("未登录 logout：401（过滤器拦截）")
    void logoutUnauthenticated() throws Exception {
        mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("未登录"));
    }

    @Test
    @DisplayName("/api/health 免登录：200")
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    @DisplayName("会话固定防护（审查 B1）：重复登录后 session id 必须更换")
    void loginChangesSessionId() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/api/auth/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", RAW_PASSWORD)))
                .andExpect(status().isOk());
        String firstId = session.getId();

        mockMvc.perform(post("/api/auth/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", RAW_PASSWORD)))
                .andExpect(status().isOk());
        String secondId = session.getId();

        org.junit.jupiter.api.Assertions.assertNotEquals(firstId, secondId,
                "登录成功后必须更换 session id（防会话固定）");
    }

    @Test
    @DisplayName("密码超过 72 字节（审查 M3）：422 而非 500")
    void loginOversizedPassword() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin", "a".repeat(100))))
                .andExpect(status().isUnprocessableEntity());
    }
}
