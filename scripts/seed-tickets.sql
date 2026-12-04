-- 压测造数：批量生成待抢工单。
-- 用法：mysql ... approval_center < scripts/seed-tickets.sql
-- 参数化靠改 SET 变量。默认 5000 条，对应设计基线 D1 的「5000 单」。
--
-- 为什么用交叉连接生成序列而不是写 5000 条 INSERT：
-- 后者会让文件几万行、diff 无法看；前者是标准做法，且行数改一个变量就行。
SET @total = 5000;
SET @tenant = 1;

DROP TEMPORARY TABLE IF EXISTS seq;
CREATE TEMPORARY TABLE seq (n INT PRIMARY KEY);
INSERT INTO seq (n)
SELECT a.i + b.i * 10 + c.i * 100 + d.i * 1000 + 1
FROM (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) a
CROSS JOIN (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) b
CROSS JOIN (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) c
CROSS JOIN (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) d
WHERE a.i + b.i * 10 + c.i * 100 + d.i * 1000 + 1 <= @total;

-- 状态直接建成 2（待抢）：压测的是抢单链路，不是建单链路。
-- ticket_no 用固定前缀 + 序号，保证唯一索引不冲突。
INSERT INTO ticket (tenant_id, ticket_no, title, content, category, priority, status, pool_id, sla_due_at)
SELECT @tenant,
       CONCAT('LOAD', LPAD(n, 8, '0')),
       CONCAT('压测工单 #', n),
       '这是压测造数生成的工单，内容固定，用于抢单链路压力测试。',
       'loadtest',
       1 + (n % 4),
       2,
       IF(n % 2 = 0, 1, 2),
       DATE_ADD(NOW(), INTERVAL 120 MINUTE)
FROM seq;

SELECT CONCAT('seeded tickets: ', COUNT(*)) AS result FROM ticket WHERE ticket_no LIKE 'LOAD%';