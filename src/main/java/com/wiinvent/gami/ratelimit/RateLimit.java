package com.wiinvent.gami.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Applies a named policy from app.rate-limit.policies to an endpoint, on top of the default policy. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    String policy();

    KeyType key() default KeyType.USER;

    enum KeyType {
        /** Authenticated user id; falls back to client IP for anonymous calls. */
        USER,
        /** Client IP. */
        IP
    }
}
