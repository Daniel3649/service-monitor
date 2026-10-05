CREATE TABLE monitored_services (
    id BIGSERIAL PRIMARY KEY,

    name VARCHAR(100) NOT NULL UNIQUE
        CHECK (btrim(name) <> ''),

    url VARCHAR(2048) NOT NULL UNIQUE
        CHECK (btrim(url) <> ''),

    expected_status_code SMALLINT NOT NULL DEFAULT 200,

    check_interval_seconds INTEGER NOT NULL,
    timeout_ms INTEGER NOT NULL,
    max_response_time_ms INTEGER NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN',

    consecutive_failures INTEGER NOT NULL DEFAULT 0,
    consecutive_successes INTEGER NOT NULL DEFAULT 0,

    last_checked_at TIMESTAMPTZ,

    next_check_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_monitored_services_expected_status
        CHECK (expected_status_code BETWEEN 100 AND 599),

    CONSTRAINT chk_monitored_services_check_interval
        CHECK (check_interval_seconds >= 5),

    CONSTRAINT chk_monitored_services_timeout
        CHECK (timeout_ms > 0),

    CONSTRAINT chk_monitored_services_response_time
        CHECK (
            max_response_time_ms > 0
                AND max_response_time_ms < timeout_ms
            ),

    CONSTRAINT chk_monitored_services_status
        CHECK (
            status IN (
                       'UNKNOWN',
                       'UP',
                       'DEGRADED',
                       'DOWN'
                )
            ),

    CONSTRAINT chk_monitored_services_failures
        CHECK (consecutive_failures >= 0),

    CONSTRAINT chk_monitored_services_successes
        CHECK (consecutive_successes >= 0),

    CONSTRAINT chk_monitored_services_counters
        CHECK (
            consecutive_failures = 0
                OR consecutive_successes = 0
            ),

    CONSTRAINT chk_monitored_services_updated_at
        CHECK (updated_at >= created_at)
);


CREATE INDEX idx_monitored_services_next_check_at
    ON monitored_services(next_check_at);
