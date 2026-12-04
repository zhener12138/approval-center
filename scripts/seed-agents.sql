-- 压测造数：批量坐席账号（800 个），用于形成真实的多坐席并发。
--
-- 为什么要造坐席而不是复用 admin 一个账号：
-- 抢单的并发上限判断是「按坐席」算的（max_concurrent=5）。
-- 如果 800 个线程都用同一个 agentId，它们会互相挤占那 5 个名额，
-- 测出来的是「单坐席争抢」，不是「800 坐席同时抢 50 单」。
-- 这不是压测细节，是把被测对象搞错了。

SET @agent_start_id = 1001;
SET @agent_count = 800;
SET @pool_a = 1;
SET @pool_b = 2;

DROP TEMPORARY TABLE IF EXISTS seq2;
CREATE TEMPORARY TABLE seq2 (n INT PRIMARY KEY);
INSERT INTO seq2 (n)
SELECT a.i + b.i * 10 + c.i * 100 + 1
FROM (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) a
CROSS JOIN (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) b
CROSS JOIN (SELECT 0 i UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4
      UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) c
WHERE a.i + b.i * 10 + c.i * 100 + 1 <= @agent_count;

-- 用户：id 1001 起，密码哈希沿用 123456 那个（压测不需要登录，直接签 token）
INSERT INTO sys_user (id, username, password_hash, real_name, dept_id, status)
SELECT @agent_start_id + n - 1,
       CONCAT('lt_agent_', n),
       '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi',
       CONCAT('压测坐席', n),
       2,
       1
FROM seq2;

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT @agent_start_id + n - 1, 3 FROM seq2;

-- 坐席：user_id 与上面一一对应，pool 交替分配，max_concurrent=5
INSERT INTO agent (id, tenant_id, user_id, pool_id, status, max_concurrent, current_load)
SELECT @agent_start_id + n - 1,
       1,
       @agent_start_id + n - 1,
       IF(n % 2 = 0, @pool_a, @pool_b),
       1,
       5,
       0
FROM seq2;

SELECT CONCAT('seeded agents: ', COUNT(*)) AS result FROM agent WHERE id >= @agent_start_id;