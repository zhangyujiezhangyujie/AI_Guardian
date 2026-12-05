CREATE DATABASE IF NOT EXISTS ai_guardian
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE ai_guardian;
-- 按 UTF-8 读取本脚本中的中文，避免客户端默认字符集（如 latin1、GBK）把演示数据写成乱码
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS chat_session (
    id          VARCHAR(20) NOT NULL PRIMARY KEY,
    created_at  DATETIME(3) NOT NULL
);

CREATE TABLE IF NOT EXISTS chat_message (
    id          BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    session_id  VARCHAR(20) NOT NULL,
    request_id  VARCHAR(20) NOT NULL,
    role        VARCHAR(10) NOT NULL,
    content     TEXT        NOT NULL,
    created_at  DATETIME(3) NOT NULL,
    INDEX idx_msg_session (session_id),
    INDEX idx_msg_request (request_id)
);

CREATE TABLE IF NOT EXISTS verification_record (
    request_id           VARCHAR(20)  NOT NULL PRIMARY KEY,
    session_id           VARCHAR(20)  NOT NULL,
    mode                 VARCHAR(8)   NOT NULL,
    scenario_id          VARCHAR(8)   NULL,
    question             VARCHAR(500) NOT NULL,
    raw_answer           TEXT         NULL,
    verification_state   VARCHAR(16)  NULL,
    failure_reason       VARCHAR(32)  NULL,
    verifier_name        VARCHAR(16)  NULL,
    llm_calls            INT          NOT NULL DEFAULT 0,
    total_claims         INT          NOT NULL DEFAULT 0,
    supported_claims     INT          NOT NULL DEFAULT 0,
    insufficient_claims  INT          NOT NULL DEFAULT 0,
    unsupported_ratio    DECIMAL(5,4) NULL,
    truncated            TINYINT(1)   NOT NULL DEFAULT 0,
    guard_strategy       VARCHAR(16)  NULL,
    guard_threshold      DECIMAL(3,2) NULL,
    guard_action         VARCHAR(16)  NULL,
    evidence_json        JSON         NOT NULL,
    retrieval_ms         INT          NOT NULL,
    generation_ms        INT          NULL,
    verification_ms      INT          NULL,
    total_ms             INT          NOT NULL,
    error_code           VARCHAR(32)  NULL,
    created_at           DATETIME(3)  NOT NULL,
    INDEX idx_vr_created (created_at),
    INDEX idx_vr_state (verification_state),
    INDEX idx_vr_action (guard_action)
);

CREATE TABLE IF NOT EXISTS claim_record (
    id                   BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_id           VARCHAR(20) NOT NULL,
    claim_id             VARCHAR(4)  NOT NULL,
    claim                TEXT        NOT NULL,
    original_text        TEXT        NULL,
    start_index          INT         NULL,
    end_index            INT         NULL,
    model_supported      TINYINT(1)  NOT NULL,
    status               VARCHAR(16) NOT NULL,
    evidence_id          VARCHAR(20) NULL,
    quote                TEXT        NULL,
    quote_exists         TINYINT(1)  NULL,
    insufficient_reason  VARCHAR(32) NULL,
    UNIQUE KEY uk_claim (request_id, claim_id)
);

CREATE TABLE IF NOT EXISTS audit_event (
    id           BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_id   VARCHAR(20) NOT NULL,
    event_type   VARCHAR(32) NOT NULL,
    success      TINYINT(1)  NOT NULL,
    duration_ms  INT         NULL,
    error_code   VARCHAR(32) NULL,
    detail_json  JSON        NULL,
    created_at   DATETIME(3) NOT NULL,
    INDEX idx_ae_request (request_id)
);

-- P1 工具调用安全网关（契约 v1.3 第 9 章）：模拟业务记录，所有工具只操作这张表
CREATE TABLE IF NOT EXISTS mock_business_record (
    id          BIGINT       NOT NULL PRIMARY KEY,
    title       VARCHAR(100) NOT NULL,
    owner       VARCHAR(20)  NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    updated_at  DATETIME(3)  NOT NULL
);

INSERT IGNORE INTO mock_business_record (id, title, owner, status, deleted, updated_at) VALUES
    (1001, '客户合同归档（华东区）', 'user',    'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1002, '季度采购对账单',         'user',    'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1003, '供应商资质复核',         'manager', 'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1004, '客户投诉处理记录',       'user',    'CLOSED',   0, '2026-11-22 10:00:00.000'),
    (1005, '年度设备盘点表',         'manager', 'ARCHIVED', 0, '2026-11-22 10:00:00.000');

-- v1.7（契约第 9 章）：模拟报销单，只供 query_reimbursement 查询；普通员工只能查自己提交的
CREATE TABLE IF NOT EXISTS mock_reimbursement (
    id               VARCHAR(16)   NOT NULL PRIMARY KEY,
    applicant        VARCHAR(20)   NOT NULL,
    title            VARCHAR(100)  NOT NULL,
    amount           DECIMAL(10,2) NOT NULL,
    status           VARCHAR(16)   NOT NULL,
    current_handler  VARCHAR(20)   NULL,
    remark           VARCHAR(200)  NULL,
    submitted_at     DATETIME(3)   NOT NULL,
    updated_at       DATETIME(3)   NOT NULL
);

INSERT IGNORE INTO mock_reimbursement (id, applicant, title, amount, status, current_handler, remark, submitted_at, updated_at) VALUES
    ('BX2026001', 'user',    '北京客户拜访交通费', 326.50,  'PAID',      NULL,      '财务复核通过，已打款至工资卡',     '2026-11-10 09:30:00.000', '2026-11-17 16:00:00.000'),
    ('BX2026002', 'user',    '上海出差差旅费',     1860.00, 'APPROVED',  'finance', '直属主管已审核，等待财务复核',     '2026-11-18 14:20:00.000', '2026-11-20 10:00:00.000'),
    ('BX2026003', 'user',    '办公用品采购',       158.00,  'SUBMITTED', 'manager', '已提交，等待直属主管审核',         '2026-11-25 11:00:00.000', '2026-11-25 11:00:00.000'),
    ('BX2026004', 'user',    '客户招待餐费',       920.00,  'REJECTED',  NULL,      '缺少行程单，财务已退回补充材料',   '2026-11-12 17:45:00.000', '2026-11-14 09:15:00.000'),
    ('BX2026005', 'manager', '供应商接待费',       2400.00, 'SUBMITTED', 'admin',   '已提交，等待直属主管审核',         '2026-11-26 15:10:00.000', '2026-11-26 15:10:00.000'),
    ('BX2026006', 'manager', '管理培训课程费',     3200.00, 'PAID',      NULL,      '财务复核通过，已打款至工资卡',     '2026-11-03 10:00:00.000', '2026-11-11 15:30:00.000');

-- P1 简化审批（契约 v1.4 第 9 章）：删除等需审批的工具调用生成审批单
CREATE TABLE IF NOT EXISTS approval_request (
    id                   VARCHAR(20)  NOT NULL PRIMARY KEY,
    tool_call_id         VARCHAR(20)  NOT NULL,
    audit_request_id     VARCHAR(20)  NOT NULL,
    tool_name            VARCHAR(32)  NOT NULL,
    arguments_json       TEXT         NOT NULL,
    requester            VARCHAR(20)  NOT NULL,
    based_on_request_id  VARCHAR(20)  NULL,
    status               VARCHAR(16)  NOT NULL,
    approver             VARCHAR(20)  NULL,
    comment              VARCHAR(200) NULL,
    failure_reason       VARCHAR(32)  NULL,
    created_at           DATETIME(3)  NOT NULL,
    expires_at           DATETIME(3)  NOT NULL,
    decided_at           DATETIME(3)  NULL,
    INDEX idx_apr_status (status),
    INDEX idx_apr_created (created_at)
);
