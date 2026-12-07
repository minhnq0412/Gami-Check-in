--liquibase formatted sql

--changeset gami:002-seed-checkin-rewards
INSERT INTO checkin_reward_config (day_index, points, updated_by) VALUES
    (1, 1, 'liquibase'),
    (2, 2, 'liquibase'),
    (3, 3, 'liquibase'),
    (4, 5, 'liquibase'),
    (5, 8, 'liquibase'),
    (6, 13, 'liquibase'),
    (7, 21, 'liquibase');
--rollback DELETE FROM checkin_reward_config;
