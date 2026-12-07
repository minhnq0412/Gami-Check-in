--liquibase formatted sql

--changeset gami:001-users
CREATE SEQUENCE users_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE users (
    id            BIGINT       PRIMARY KEY,
    username      VARCHAR(50)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    full_name     VARCHAR(100) NOT NULL,
    avatar_url    VARCHAR(500),
    role          VARCHAR(20)  NOT NULL DEFAULT 'USER',
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    lotus_point   BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_users_lotus_point_non_negative CHECK (lotus_point >= 0)
);
CREATE UNIQUE INDEX uk_users_username ON users (username);
--rollback DROP TABLE users; DROP SEQUENCE users_seq;

--changeset gami:001-checkin-reward-config
CREATE TABLE checkin_reward_config (
    day_index  SMALLINT    PRIMARY KEY,
    points     INT         NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(50),
    CONSTRAINT ck_reward_day_index CHECK (day_index BETWEEN 1 AND 31),
    CONSTRAINT ck_reward_points CHECK (points > 0)
);
--rollback DROP TABLE checkin_reward_config;

--changeset gami:001-checkin-record
CREATE SEQUENCE checkin_record_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE checkin_record (
    id            BIGINT      PRIMARY KEY,
    user_id       BIGINT      NOT NULL REFERENCES users (id),
    checkin_date  DATE        NOT NULL,
    checkin_month INT         NOT NULL,
    day_index     SMALLINT    NOT NULL,
    points        INT         NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_checkin_day_index CHECK (day_index BETWEEN 1 AND 31)
);
-- Last line of defence against double check-in, independent of Redis.
CREATE UNIQUE INDEX uk_checkin_user_date ON checkin_record (user_id, checkin_date);
-- Prevents two check-ins in the same month from claiming the same reward slot.
-- Also serves "records of user X in month Y" lookups used to rebuild the Redis bitmap.
CREATE UNIQUE INDEX uk_checkin_user_month_slot ON checkin_record (user_id, checkin_month, day_index);
--rollback DROP TABLE checkin_record; DROP SEQUENCE checkin_record_seq;

--changeset gami:001-point-transaction
CREATE SEQUENCE point_transaction_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE point_transaction (
    id              BIGINT       PRIMARY KEY,
    user_id         BIGINT       NOT NULL REFERENCES users (id),
    type            VARCHAR(20)  NOT NULL,
    amount          BIGINT       NOT NULL,
    balance_after   BIGINT       NOT NULL,
    reference_id    VARCHAR(64),
    idempotency_key VARCHAR(64),
    description     VARCHAR(255),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- Covers paginated history ordered by newest first, with and without type filter.
CREATE INDEX idx_point_tx_user_created ON point_transaction (user_id, created_at DESC, id DESC);
CREATE INDEX idx_point_tx_user_type_created ON point_transaction (user_id, type, created_at DESC, id DESC);
CREATE UNIQUE INDEX uk_point_tx_user_idem ON point_transaction (user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
--rollback DROP TABLE point_transaction; DROP SEQUENCE point_transaction_seq;

--changeset gami:001-refresh-token
CREATE SEQUENCE refresh_token_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE refresh_token (
    id          BIGINT      PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    token_hash  CHAR(64)    NOT NULL,
    family_id   UUID        NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    revoked_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_refresh_token_hash ON refresh_token (token_hash);
CREATE INDEX idx_refresh_token_family ON refresh_token (family_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_token_expires ON refresh_token (expires_at);
--rollback DROP TABLE refresh_token; DROP SEQUENCE refresh_token_seq;

--changeset gami:001-outbox
CREATE SEQUENCE outbox_event_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE outbox_event (
    id              BIGINT       PRIMARY KEY,
    aggregate_type  VARCHAR(50)  NOT NULL,
    aggregate_id    VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(50)  NOT NULL,
    payload         JSONB        NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts        INT          NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_error      VARCHAR(500),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);
-- Partial index: the relay only ever scans pending rows, which stay a small fraction of the table.
CREATE INDEX idx_outbox_pending ON outbox_event (next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_outbox_published_at ON outbox_event (published_at) WHERE status = 'PUBLISHED';
--rollback DROP TABLE outbox_event; DROP SEQUENCE outbox_event_seq;
