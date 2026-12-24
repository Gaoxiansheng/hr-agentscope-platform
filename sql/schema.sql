-- =============================================================================
-- HR AgentScope Platform - MySQL 8.0 / H2(MySQL Mode) 兼容 DDL
-- 同时供业务数据与 AgentScope MySQL 状态/技能/审计持久化使用
-- =============================================================================

CREATE TABLE IF NOT EXISTS hr_department (
    id              VARCHAR(32) PRIMARY KEY,
    name            VARCHAR(100) NOT NULL,
    parent_id       VARCHAR(32),
    leader_id       VARCHAR(32),
    headcount_budget INT DEFAULT 0,
    created_at      DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_employee (
    id                  VARCHAR(32) PRIMARY KEY,
    employee_no         VARCHAR(24) NOT NULL UNIQUE,
    name                VARCHAR(64) NOT NULL,
    gender              VARCHAR(16),
    birth_date          VARCHAR(20),
    id_card_masked      VARCHAR(64),
    phone               VARCHAR(32),
    email               VARCHAR(128),
    department_id       VARCHAR(32) NOT NULL,
    department_name     VARCHAR(100) NOT NULL,
    position            VARCHAR(100) NOT NULL,
    job_level           VARCHAR(32),
    employment_type     VARCHAR(24) DEFAULT 'FULL_TIME',
    status              VARCHAR(24) NOT NULL DEFAULT 'PROBATION',
    hire_date           VARCHAR(20),
    regular_date        VARCHAR(20),
    contract_end_date   VARCHAR(20),
    manager_id          VARCHAR(32),
    location            VARCHAR(64),
    salary_monthly      DECIMAL(12,2) DEFAULT 0,
    social_security_city VARCHAR(64),
    leave_annual_total  INT DEFAULT 10,
    leave_annual_used   INT DEFAULT 0,
    remark              TEXT,
    version             INT DEFAULT 0,
    created_at          DATETIME NOT NULL,
    updated_at          DATETIME NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hr_employee_dept ON hr_employee(department_id);
CREATE INDEX IF NOT EXISTS idx_hr_employee_status ON hr_employee(status);

CREATE TABLE IF NOT EXISTS hr_employment_event (
    id              VARCHAR(32) PRIMARY KEY,
    employee_id     VARCHAR(32) NOT NULL,
    employee_no     VARCHAR(24),
    event_type      VARCHAR(32) NOT NULL,
    before_snapshot TEXT,
    after_snapshot  TEXT,
    reason          TEXT,
    operator_id     VARCHAR(32),
    operator_name   VARCHAR(64),
    effective_date  VARCHAR(20),
    created_at      DATETIME NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hr_event_employee ON hr_employment_event(employee_id);

CREATE TABLE IF NOT EXISTS hr_candidate (
    id              VARCHAR(32) PRIMARY KEY,
    name            VARCHAR(64) NOT NULL,
    phone           VARCHAR(32),
    email           VARCHAR(128),
    position        VARCHAR(100),
    department_id   VARCHAR(32),
    stage           VARCHAR(32) DEFAULT 'SCREENING',
    source          VARCHAR(64),
    interviewer     VARCHAR(64),
    expected_salary DECIMAL(12,2) DEFAULT 0,
    remark          TEXT,
    created_at      DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_leave_request (
    id           VARCHAR(32) PRIMARY KEY,
    employee_id  VARCHAR(32) NOT NULL,
    employee_name VARCHAR(64),
    leave_type   VARCHAR(32) NOT NULL,
    start_date   VARCHAR(20) NOT NULL,
    end_date     VARCHAR(20) NOT NULL,
    days         DECIMAL(6,1) NOT NULL,
    reason       TEXT,
    status       VARCHAR(24) DEFAULT 'PENDING',
    approver     VARCHAR(64),
    created_at   DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_performance_review (
    id           VARCHAR(32) PRIMARY KEY,
    employee_id  VARCHAR(32) NOT NULL,
    employee_name VARCHAR(64),
    period       VARCHAR(32) NOT NULL,
    score        DECIMAL(5,2),
    grade        VARCHAR(16),
    reviewer     VARCHAR(64),
    comment      TEXT,
    created_at   DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_training_plan (
    id           VARCHAR(32) PRIMARY KEY,
    employee_id  VARCHAR(32) NOT NULL,
    employee_name VARCHAR(64),
    course_name  VARCHAR(128) NOT NULL,
    planned_date VARCHAR(20),
    status       VARCHAR(24) DEFAULT 'PLANNED',
    created_at   DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_policy_document (
    id          VARCHAR(32) PRIMARY KEY,
    title       VARCHAR(200) NOT NULL,
    category    VARCHAR(64) NOT NULL,
    content     TEXT NOT NULL,
    version     VARCHAR(24) DEFAULT '1.0',
    enabled     BOOLEAN DEFAULT TRUE,
    created_at  DATETIME NOT NULL,
    updated_at  DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_skill_definition (
    id                  VARCHAR(64) PRIMARY KEY,
    name                VARCHAR(128) NOT NULL,
    description         TEXT,
    category            VARCHAR(64),
    steps_json          TEXT NOT NULL,
    permission_required VARCHAR(64) DEFAULT 'hr:read',
    enabled             BOOLEAN DEFAULT TRUE,
    created_at          DATETIME NOT NULL,
    updated_at          DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_permission_policy (
    id            VARCHAR(32) PRIMARY KEY,
    role_code     VARCHAR(32) NOT NULL,
    tool_name     VARCHAR(128) NOT NULL,
    decision      VARCHAR(16) NOT NULL,
    rule_content  TEXT,
    description   VARCHAR(255),
    updated_at    DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_chat_session (
    id          VARCHAR(64) PRIMARY KEY,
    user_id     VARCHAR(64) NOT NULL,
    agent_id    VARCHAR(64),
    title       VARCHAR(200),
    status      VARCHAR(24) DEFAULT 'ACTIVE',
    created_at  DATETIME NOT NULL,
    updated_at  DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_skill_execution (
    id            VARCHAR(64) PRIMARY KEY,
    skill_id      VARCHAR(64) NOT NULL,
    session_id    VARCHAR(64),
    user_id       VARCHAR(64),
    status        VARCHAR(24) NOT NULL,
    current_step  VARCHAR(128),
    result_json   TEXT,
    created_at    DATETIME NOT NULL,
    updated_at    DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS hr_agent_audit (
    id           VARCHAR(64) PRIMARY KEY,
    session_id   VARCHAR(64),
    user_id      VARCHAR(64),
    agent_id     VARCHAR(64),
    event_type   VARCHAR(64),
    tool_name    VARCHAR(128),
    tool_input   TEXT,
    tool_output  TEXT,
    decision     VARCHAR(32),
    cost_ms      BIGINT DEFAULT 0,
    created_at   DATETIME NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hr_audit_session ON hr_agent_audit(session_id);
CREATE INDEX IF NOT EXISTS idx_hr_audit_created ON hr_agent_audit(created_at);
