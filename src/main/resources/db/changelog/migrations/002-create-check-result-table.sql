CREATE TABLE check_results (
    id BIGSERIAL PRIMARY KEY,

    service_id BIGINT NOT NULL
        REFERENCES monitored_services(id)
            ON DELETE CASCADE,

    checked_at TIMESTAMPTZ NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    http_status_code SMALLINT,

    response_time_ms INTEGER,

    result VARCHAR(20) NOT NULL,

    error_message TEXT,

    CONSTRAINT chk_check_results_http_status
        CHECK (
            http_status_code BETWEEN 100 AND 599
            ),

    CONSTRAINT chk_check_results_response_time
        CHECK (
            response_time_ms >= 0
            ),

    CONSTRAINT chk_check_results_result
        CHECK (
            result IN (
                       'SUCCESS',
                       'DEGRADED',
                       'FAILURE'
                )
            ),

    CONSTRAINT chk_check_results_success_data
        CHECK (
            result NOT IN ('SUCCESS', 'DEGRADED')
                OR (
                http_status_code IS NOT NULL
                    AND response_time_ms IS NOT NULL
                )
            )
);

CREATE INDEX idx_check_results_service_checked_at
    ON check_results(service_id, checked_at DESC);
