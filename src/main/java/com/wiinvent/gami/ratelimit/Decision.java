package com.wiinvent.gami.ratelimit;

public record Decision(boolean allowed, long limit, long remaining, long retryAfterMs) {
}
