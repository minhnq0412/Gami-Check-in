package com.wiinvent.gami.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class OutboxWriter {

    private final OutboxRepository repository;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** Must join the caller's transaction: the event is committed if and only if the business change is. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String aggregateType, Object aggregateId, String eventType, Object payload) {
        Instant now = clock.instant();
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType(aggregateType);
        event.setAggregateId(String.valueOf(aggregateId));
        event.setEventType(eventType);
        event.setPayload(toJson(payload));
        event.setNextAttemptAt(now);
        event.setCreatedAt(now);
        repository.save(event);
    }

    private String toJson(Object payload) {
        try {
            return mapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Outbox payload is not serializable", e);
        }
    }
}
