-- Mintara PostgreSQL Initial Schema (V001) — Tenant-Isolated Hosted & Self-Hosted Backend

CREATE TABLE IF NOT EXISTS tenants (
    id UUID PRIMARY KEY,
    email_hash TEXT NOT NULL UNIQUE,
    password_hash TEXT,
    google_sub TEXT UNIQUE,
    tier TEXT NOT NULL DEFAULT 'FREE',
    created_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at_utc TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS sync_operations (
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    operation_id UUID NOT NULL,
    device_id UUID NOT NULL,
    entity_type TEXT NOT NULL,
    entity_id UUID NOT NULL,
    operation_type TEXT NOT NULL,
    server_version BIGINT NOT NULL,
    payload_json JSONB NOT NULL,
    applied_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, operation_id)
);

CREATE TABLE IF NOT EXISTS payment_webhook_events (
    provider TEXT NOT NULL,
    provider_event_id TEXT NOT NULL,
    tenant_id UUID REFERENCES tenants(id),
    payload_sha256 TEXT NOT NULL,
    processed_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (provider, provider_event_id)
);

CREATE TABLE IF NOT EXISTS public_request_links (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    token_hash TEXT NOT NULL UNIQUE,
    public_parameters_json JSONB NOT NULL,
    max_requests INTEGER NOT NULL DEFAULT 20,
    request_count INTEGER NOT NULL DEFAULT 0,
    expires_at_utc TIMESTAMPTZ,
    revoked_at_utc TIMESTAMPTZ,
    created_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS uploaded_files (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    object_key TEXT NOT NULL UNIQUE,
    sanitized_filename TEXT NOT NULL,
    verified_format TEXT NOT NULL,
    sha256_hex TEXT NOT NULL,
    scan_status TEXT NOT NULL,
    size_bytes BIGINT NOT NULL,
    retention_expires_at_utc TIMESTAMPTZ NOT NULL,
    created_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
