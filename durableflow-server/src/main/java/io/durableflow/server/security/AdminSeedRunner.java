package io.durableflow.server.security;

import io.durableflow.server.DurableFlowProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Seeds an initial {@code ADMIN} user on first startup from {@code DURABLEFLOW_ADMIN_USER}
 * and {@code DURABLEFLOW_ADMIN_PASSWORD} when the {@code users} table is empty.
 */
@Component
public class AdminSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeedRunner.class);

    private final SecurityRepository securityRepository;
    private final PasswordEncoder passwordEncoder;
    private final DurableFlowProperties properties;

    public AdminSeedRunner(
            SecurityRepository securityRepository,
            PasswordEncoder passwordEncoder,
            DurableFlowProperties properties
    ) {
        this.securityRepository = securityRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String user = properties.security().adminUser();
        String pass = properties.security().adminPassword();
        if (user != null && !user.isBlank() && pass != null && !pass.isBlank()) {
            securityRepository.seedAdminIfEmpty(user, pass, passwordEncoder);
            log.info("Verified initial admin user configuration for '{}'", user);
        }
    }
}
