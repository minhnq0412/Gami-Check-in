package com.wiinvent.gami.ratelimit;

import com.wiinvent.gami.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Runs after authentication, so per-user limits key on the verified user id rather than anything the client
 * sends. Every API call pays the default policy (per user, or per IP when anonymous); endpoints annotated with
 * {@link RateLimit} pay their own policy as well. Headers describe the tightest bucket that applied.
 */
@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RedisTokenBucket buckets;
    private final RateLimitProperties props;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!props.enabled() || !(handler instanceof HandlerMethod method)) {
            return true;
        }
        Long userId = currentUserId();
        String ip = request.getRemoteAddr();

        String defaultPolicy = userId != null ? props.defaultAuthenticatedPolicy() : props.defaultAnonymousPolicy();
        String defaultSubject = userId != null ? "u:" + userId : "ip:" + ip;
        Decision tightest = consume(defaultPolicy, defaultSubject);

        RateLimit annotation = method.getMethodAnnotation(RateLimit.class);
        if (annotation != null) {
            String subject = annotation.key() == RateLimit.KeyType.USER && userId != null ? "u:" + userId : "ip:" + ip;
            Decision specific = consume(annotation.policy(), subject);
            if (specific.remaining() < tightest.remaining() || !specific.allowed()) {
                tightest = specific;
            }
        }
        response.setHeader("X-RateLimit-Limit", String.valueOf(tightest.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(tightest.remaining()));
        return true;
    }

    private Decision consume(String policyName, String subject) {
        Decision decision = buckets.tryConsume("rl:" + policyName + ":" + subject, props.policy(policyName));
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision);
        }
        return decision;
    }

    private static Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthUser user) {
            return user.id();
        }
        return null;
    }
}
