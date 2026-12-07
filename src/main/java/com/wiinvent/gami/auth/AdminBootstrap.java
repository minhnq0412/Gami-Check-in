package com.wiinvent.gami.auth;

import com.wiinvent.gami.config.SecurityProperties;
import com.wiinvent.gami.user.Role;
import com.wiinvent.gami.user.User;
import com.wiinvent.gami.user.UserRepository;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Creates the first ADMIN from ADMIN_USERNAME / ADMIN_PASSWORD, so no credential lives in migrations. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {

    private final SecurityProperties props;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        SecurityProperties.BootstrapAdmin admin = props.bootstrapAdmin();
        if (admin == null || !StringUtils.hasText(admin.username()) || !StringUtils.hasText(admin.password())) {
            return;
        }
        String username = admin.username().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByUsername(username)) {
            return;
        }
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(admin.password()));
        user.setFullName("Administrator");
        user.setRole(Role.ADMIN);
        try {
            userRepository.save(user);
            log.info("Bootstrap admin '{}' created", username);
        } catch (DataIntegrityViolationException e) {
            log.debug("Bootstrap admin already created by another instance");
        }
    }
}
