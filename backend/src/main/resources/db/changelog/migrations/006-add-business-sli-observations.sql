ALTER TABLE monitored_services
    ADD COLUMN first_failure_at TIMESTAMPTZ,
    ADD COLUMN first_recovery_at TIMESTAMPTZ;
