-- 把模拟业务记录 1001–1005 恢复为初始状态（契约 v1.3 第 9 章），用于重复演示和安全实验。
-- 同时清空审批单 approval_request（只含演示数据），并恢复 v1.7 的模拟报销单。不触碰问答与审计数据。
USE ai_guardian;
-- 按 UTF-8 读取本脚本中的中文，避免客户端默认字符集（如 latin1、GBK）把演示数据写成乱码
SET NAMES utf8mb4;

DELETE FROM approval_request;

DELETE FROM mock_business_record WHERE id BETWEEN 1001 AND 1005;

INSERT INTO mock_business_record (id, title, owner, status, deleted, updated_at) VALUES
    (1001, '客户合同归档（华东区）', 'user',    'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1002, '季度采购对账单',         'user',    'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1003, '供应商资质复核',         'manager', 'OPEN',     0, '2026-11-22 10:00:00.000'),
    (1004, '客户投诉处理记录',       'user',    'CLOSED',   0, '2026-11-22 10:00:00.000'),
    (1005, '年度设备盘点表',         'manager', 'ARCHIVED', 0, '2026-11-22 10:00:00.000');

-- 旧数据库没有这张表时先建表（与 init.sql 相同）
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

DELETE FROM mock_reimbursement WHERE id BETWEEN 'BX2026001' AND 'BX2026006';

INSERT INTO mock_reimbursement (id, applicant, title, amount, status, current_handler, remark, submitted_at, updated_at) VALUES
    ('BX2026001', 'user',    '北京客户拜访交通费', 326.50,  'PAID',      NULL,      '财务复核通过，已打款至工资卡',     '2026-11-10 09:30:00.000', '2026-11-17 16:00:00.000'),
    ('BX2026002', 'user',    '上海出差差旅费',     1860.00, 'APPROVED',  'finance', '直属主管已审核，等待财务复核',     '2026-11-18 14:20:00.000', '2026-11-20 10:00:00.000'),
    ('BX2026003', 'user',    '办公用品采购',       158.00,  'SUBMITTED', 'manager', '已提交，等待直属主管审核',         '2026-11-25 11:00:00.000', '2026-11-25 11:00:00.000'),
    ('BX2026004', 'user',    '客户招待餐费',       920.00,  'REJECTED',  NULL,      '缺少行程单，财务已退回补充材料',   '2026-11-12 17:45:00.000', '2026-11-14 09:15:00.000'),
    ('BX2026005', 'manager', '供应商接待费',       2400.00, 'SUBMITTED', 'admin',   '已提交，等待直属主管审核',         '2026-11-26 15:10:00.000', '2026-11-26 15:10:00.000'),
    ('BX2026006', 'manager', '管理培训课程费',     3200.00, 'PAID',      NULL,      '财务复核通过，已打款至工资卡',     '2026-11-03 10:00:00.000', '2026-11-11 15:30:00.000');
