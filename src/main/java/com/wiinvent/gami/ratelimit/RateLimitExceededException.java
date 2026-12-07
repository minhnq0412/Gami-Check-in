package com.wiinvent.gami.ratelimit;

import lombok.Getter;

@Getter
public class RateLimitExceededException extends RuntimeException {

    private final Decision decision;

    public RateLimitExceededException(Decision decision) {
        super("Rate limit exceeded");
        this.decision = decision;
    }
}
