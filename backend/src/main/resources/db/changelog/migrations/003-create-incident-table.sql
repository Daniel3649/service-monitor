CREATE TABLE incidents (
    id BIGSERIAL PRIMARY KEY,

    service_id BIGINT NOT NULL
        REFERENCES monitored_services(id)
            ON DELETE CASCADE,

    started_at TIMESTAMPTZ NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    resolved_at TIMESTAMPTZ,

    CONSTRAINT chk_incidents_resolved_at
        CHECK (
            resolved_at IS NULL
                OR resolved_at >= started_at
            )
);


CREATE UNIQUE INDEX uq_incidents_open_service
    ON incidents(service_id)
    WHERE resolved_at IS NULL;


CREATE INDEX idx_incidents_service_started_at
    ON incidents(service_id, started_at DESC);
