package com.contesthelper.config;

import com.contesthelper.model.Role;
import com.contesthelper.model.User;
import com.contesthelper.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 初始管理员播种 — users 表无管理员时从环境变量 ADMIN_PASSWORD 创建 admin 账号。
 *
 * <p>规则：
 * <ul>
 *   <li>已有管理员 → 跳过（幂等）</li>
 *   <li>无管理员且 ADMIN_PASSWORD 未设置：prod 下启动失败并提示；非 prod 记录 WARN 并跳过（不创建弱口令账号）</li>
 *   <li>无管理员且 ADMIN_PASSWORD 已设置：创建 admin（BCrypt 哈希存储）</li>
 * </ul>
 */
@Component
public class AdminUserInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminUserInitializer.class);

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final AppProperties props;
    private final Environment environment;

    public AdminUserInitializer(UserRepository userRepository, BCryptPasswordEncoder passwordEncoder,
                                AppProperties props, Environment environment) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.props = props;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.countByRole(Role.ADMIN) > 0) {
            log.info("users 表已存在管理员账号，跳过初始管理员创建");
            return;
        }
        String adminPassword = props.getAdminPassword();
        if (adminPassword == null || adminPassword.isBlank()) {
            if (environment.acceptsProfiles(Profiles.of("prod"))) {
                throw new IllegalStateException(
                        "users 表无管理员且未设置 ADMIN_PASSWORD 环境变量：生产环境必须通过 ADMIN_PASSWORD "
                                + "创建初始管理员。请设置 ADMIN_PASSWORD 后重启应用。");
            }
            log.warn("users 表无管理员且未设置 ADMIN_PASSWORD，跳过初始管理员创建（非生产环境）");
            return;
        }
        User admin = User.builder()
                .username("admin")
                .password(passwordEncoder.encode(adminPassword))
                .role(Role.ADMIN)
                .build();
        userRepository.save(admin);
        log.info("已创建初始管理员账号 admin（role=ADMIN）");
    }
}
