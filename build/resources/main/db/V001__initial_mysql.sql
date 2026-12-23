-- Mintara MySQL 8 Initial Schema (V001) — Tenant-Isolated Hosted & Self-Hosted Backend

CREATE TABLE IF NOT EXISTS tenants (
    id CHAR(36) PRIMARY KEY,
    email_hash VARCHAR(128) NOT NULL UNIQUE,
    password_hash TEXT,
    google_sub VARCHAR(255) UNIQUE,
    tier VARCHAR(32) NOT NULL DEFAULT 'FREE',
    created_at_utc TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    deleted_at_utc TIMESTAMP(3) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sync_operations (
    tenant_id CHAR(36) NOT NULL,
    operation_id CHAR(36) NOT NULL,
    device_id CHAR(36) NOT NULL,
    entity_type VARCHAR(64) NOT NULL,
    entity_id CHAR(36) NOT NULL,
    operation_type VARCHAR(32) NOT NULL,
    server_version BIGINT NOT NULL,
    payload_json JSON NOT NULL,
    applied_at_utc TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (tenant_id, operation_id),
    CONSTRAINT fk_sync_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS payment_webhook_events (
    provider VARCHAR(32) NOT NULL,
    provider_event_id VARCHAR(191) NOT NULL,
    tenant_id CHAR(36) NULL,
    payload_sha256 CHAR(64) NOT NULL,
    processed_at_utc TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (provider, provider_event_id),
    CONSTRAINT fk_webhook_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS public_request_links (
    id CHAR(36) PRIMARY KEY,
    tenant_id CHAR(36) NOT NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    public_parameters_json JSON NOT NULL,
    max_requests INT NOT NULL DEFAULT 20,
    request_count INT NOT NULL DEFAULT 0,
    expires_at_utc TIMESTAMP(3) NULL,
    revoked_at_utc TIMESTAMP(3) NULL,
    created_at_utc TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_links_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS uploaded_files (
    id CHAR(36) PRIMARY KEY,
    tenant_id CHAR(36) NOT NULL,
    object_key VARCHAR(255) NOT NULL UNIQUE,
    sanitized_filename VARCHAR(255) NOT NULL,
    verified_format VARCHAR(32) NOT NULL,
    sha256_hex CHAR(64) NOT NULL,
    scan_status VARCHAR(32) NOT NULL,
    size_bytes BIGINT NOT NULL,
    retention_expires_at_utc TIMESTAMP(3) NOT NULL,
    created_at_utc TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_files_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
