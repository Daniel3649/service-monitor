ALTER TABLE monitored_services
    ADD COLUMN claim_token UUID,
    ADD COLUMN claimed_until TIMESTAMPTZ,
    ADD CONSTRAINT chk_monitored_services_claim
        CHECK ((claim_token IS NULL) = (claimed_until IS NULL));
