CREATE TABLE monitored_projects (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    github_owner VARCHAR(39) NOT NULL,
    github_repo VARCHAR(100) NOT NULL,
    default_branch VARCHAR(200) COLLATE utf8mb4_bin NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    last_scanned_at DATETIME(6),
    checked_hashes MEDIUMTEXT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_project (github_owner, github_repo, default_branch),
    INDEX ix_active (is_active, last_scanned_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE discovered_updates (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    technology VARCHAR(180) NOT NULL,
    release_version VARCHAR(100) NOT NULL,
    update_type VARCHAR(24) NOT NULL,
    source_url VARCHAR(2048) NOT NULL,
    release_notes MEDIUMTEXT NOT NULL,
    dedup_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    published_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_release (dedup_hash),
    INDEX ix_technology_date (technology, published_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE report_logs (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    report_date DATE NOT NULL,
    total_updates_found INT NOT NULL,
    relevant_recommendations INT NOT NULL,
    email_sent BOOLEAN NOT NULL DEFAULT FALSE,
    html_snapshot MEDIUMTEXT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (project_id) REFERENCES monitored_projects(id),
    INDEX ix_project_report (project_id, report_date, email_sent)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE recommendations (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    update_id BIGINT NOT NULL,
    report_id BIGINT,
    priority VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL,
    current_version VARCHAR(100) NOT NULL,
    recommended_version VARCHAR(100) NOT NULL,
    file_path VARCHAR(1024) COLLATE utf8mb4_bin NOT NULL,
    code_location VARCHAR(128) NOT NULL,
    existing_snippet TEXT NOT NULL,
    suggested_snippet TEXT NOT NULL,
    reason_summary TEXT NOT NULL,
    expected_benefits TEXT NOT NULL,
    risks_and_breaking_changes TEXT NOT NULL,
    migration_steps TEXT NOT NULL,
    is_emailed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (project_id) REFERENCES monitored_projects(id),
    FOREIGN KEY (update_id) REFERENCES discovered_updates(id),
    FOREIGN KEY (report_id) REFERENCES report_logs(id),
    UNIQUE KEY uq_impact (project_id, update_id, file_path(200)),
    INDEX ix_pending (project_id, is_emailed, priority, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
