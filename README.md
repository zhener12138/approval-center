# approval-center · 工单抢单与审批中心

一个把「高并发抢单」和「分布式审批流」放在同一个业务系统里的后端项目。
抢单解决的是**热点资源争抢**（800 坐席抢 5000 张工单），审批解决的是**长事务状态机 + 多实例定时任务**。

> 所有数字都来自本机实测，出处见 [docs/压测报告.md](docs/压测报告.md)。没有跑过的能力本文档不写。

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 / 运行时 | Java 21 |
| 框架 | Spring Boot 3.4.1、Spring Security、Spring WebSocket |
| 持久层 | MyBatis-Plus 3.5.9、MySQL 8、Flyway 10（5 个迁移脚本）|
| 缓存 / 协调 | Redis（Lettuce），3 段 Lua 脚本承担抢单闸门 |
| 消息 | RabbitMQ（死信 TTL 做 15 分钟到期释放），可降级为进程内定时器 |
| 鉴权 | JWT（HS384，jjwt 0.12.6）|
| 文档 | springdoc-openapi 2.8.6 |
| 前端 | 零构建静态页 `src/main/resources/static/index.html` |

## 核心设计（先说清楚抢单为什么这么写）

抢单链路是六步，每一道闸都在挡同一种失败的不同形态：

| 步 | 动作 | 挡什么 |
|---|---|---|
| 1 | `X-Request-Id` 幂等快路径查 Redis | 客户端超时重试重复抢 |
| 2 | `SETNX` 短锁（10 秒，不等待）| 同一 requestId 并发打进来 |
| 3 | **Lua 原子脚本**：校验坐席在线 → 查并发上限 → `SET owner NX EX` → `INCR load` | 超卖、超并发。四步在 Redis 里一次原子完成 |
| 4 | **DB 条件更新**：`WHERE id=? AND owner_id IS NULL AND status=2` | Lua 占位成功但 DB 已被别人写走（宁可少卖）|
| 5 | DB 失败则**回滚 Redis**（走 release 脚本，不是裸 DEL）| Redis 与 DB 长期不一致 |
| 6 | 异步批量落 `ticket_grab_record` + 投递延迟释放消息 | 观测与 15 分钟自动回池 |

三个关键取舍，各有 ADR：

- **宁可少卖，绝不超抢**：DB 条件更新失败就回滚 Redis，允许资源空转，不允许两个人同时持有一张单。
- **Redis 挂了直接拒绝，不降级到 DB**：降级会把 2000 QPS 打到 20 连接的连接池，从「抢不到」变成「全站不可用」。
- **幂等存的是结果不是锁**：重复请求必须拿到同一个答案，存锁只能挡住第二个请求，挡不住它返回错误答案。

## 目录结构

```
src/main/java/com/flowgo/
  common/api/      统一响应、错误码、全局异常、TraceId
  config/          MyBatis-Plus、Redis 脚本、Rabbit、线程池、调度器、OpenAPI、CORS
  security/        JWT 签发校验、过滤器、当前用户上下文
  module/
    auth/          登录、当前用户、登出
    rbac/          用户 / 角色 / 部门 + scope/ 数据权限（注解 + 拦截器动态拼 WHERE）
    ticket/        工单域：实体、Mapper、GrabService、DispatchService、SlaScanner、状态机
    flow/          审批流：流程定义、实例、任务、会签、审批人解析
    notify/        站内信 + WebSocket 推送
    attachment/    附件上传下载（本地磁盘 + SHA256 + 路径越界校验）
    export/        工单 CSV 导出（UTF-8 BOM + RFC 4180）
src/main/resources/
  db/migration/    V1 基础权限 → V2 工单域 → V3 索引与种子 → V4 流程种子 → V5 附件
  lua/             grab_ticket / release_ticket / adopt_ticket
  static/          index.html 抢单控制台
scripts/           造数 SQL、一致性比对脚本、幂等复现脚本
docs/              设计基线、架构与 ADR、压测报告、面试 20 问、炸点复现手册
```

## 快速启动

### 前置

- JDK 21、Maven 3.9+（3.6.3 实测可用但会有插件解析告警）
- MySQL 8（本机默认 3306）、Redis（本机默认 6379）
- RabbitMQ **可选**：`app.release.broker=local` 时不连 Broker

### 1. 建库建账号

```sql
CREATE DATABASE IF NOT EXISTS approval_center DEFAULT CHARSET utf8mb4;
CREATE USER IF NOT EXISTS 'flowgo'@'localhost' IDENTIFIED WITH mysql_native_password BY 'flowgo123456';
GRANT ALL PRIVILEGES ON approval_center.* TO 'flowgo'@'localhost';
FLUSH PRIVILEGES;
```

### 2. 启动（本机 MySQL + Redis，不走 Docker）

```bash
mvn -Dmaven.repo.local=.m2repo spring-boot:run \
  -Dspring-boot.run.profiles=local \
  -Dspring-boot.run.arguments=--server.port=8081
```

`local` profile 做了四件事：连 3306/6379、关掉 RabbitMQ 监听、把延迟释放计时器换成进程内实现、关掉 Rabbit health 指标（否则 `/actuator/health` 永远 DOWN）。

启动成功的标志：

```
Successfully applied 5 migrations to schema approval_center, now at version v5
Tomcat started on port 8081
Started ApprovalCenterApplication in ~7 seconds
```

`curl http://127.0.0.1:8081/actuator/health` 应返回 `{"status":"UP"}`。

> `docker-compose.yml` 用的是 3307/6380/5673 端口那套，**本机 Docker Desktop 因沙箱权限起不来，未验证**。有 Docker 的环境可以试，失败请回退到上面的本机方案。

### 3. 打开控制台

浏览器访问 `http://127.0.0.1:8081/index.html`，用 `agent1 / 123456` 登录。

页面能做的四件事：拉待抢工单池、抢单、同一 requestId 连点 20 次看幂等、三个坐席并发抢同一张单看互斥。

### 4. 账号

| 账号 | 密码 | 角色 | 说明 |
|---|---|---|---|
| admin | 123456 | 管理员 | 全部权限，也是唯一能建单的种子账号 |
| leader | 123456 | 组长 | 审批人（部门 3 的 LEADER，走「发起人主管」解析）|
| agent1 / agent2 | 123456 | 坐席 | 售后池（pool 1）|
| agent3 | 123456 | 坐席 | 技术池（pool 2）|

客户角色（role 4）已建但**没有种子用户**，需要客户身份时自行插一条 `sys_user` + `sys_user_role(user_id, 4)`。

## 压测怎么做

压测要用**独立库 + 独立 Redis db**，否则旧实例的定时任务会在背后抢单，数据全脏。

```bash
# 1. 独立库与 Redis db3：application-load3.yml
CREATE DATABASE approval_center_load3 DEFAULT CHARSET utf8mb4;

# 2. 起服务
mvn -Dmaven.repo.local=.m2repo spring-boot:run \
  -Dspring-boot.run.profiles=load3 \
  -Dspring-boot.run.arguments=--server.port=8111

# 3. 造数：800 坐席 + 5000 待抢工单
mysql -u flowgo -pflowgo123456 approval_center_load3 < scripts/seed-agents.sql
mysql -u flowgo -pflowgo123456 approval_center_load3 < scripts/seed-tickets.sql

# 4. 复位（每轮压测前必做）
mysql -u flowgo -pflowgo123456 approval_center_load3 \
  -e "DELETE FROM ticket_grab_record; UPDATE ticket SET owner_id=NULL,status=2,grab_expire_at=NULL,version=version+1; UPDATE agent SET current_load=0;"
redis-cli -n 3 FLUSHDB

# 5. 压测（参数必须写成 --key=value，写空格会被静默忽略）
mvn -o dependency:build-classpath -Dmdep.outputFile=target/cp.txt
java -Dfile.encoding=UTF-8 -cp "target/classes;$(cat target/cp.txt)" com.flowgo.tools.GrabLoadTest \
  --base=http://127.0.0.1:8111 \
  --secret=local-dev-only-secret-at-least-32-bytes-long-0001 \
  --agents=800 --duration=30 --min-id=1 --max-id=5000
```

压测客户端是自研的：每个线程独立签一个坐席的 token（并发上限按坐席算，共用 token 等于测错对象）、全局闸门同时起跑、每请求独立 `X-Request-Id`（否则测到的是幂等快路径）。

### 实测结果（30 秒 / 800 坐席 / 5000 工单）

| 指标 | 数值 |
|---|---|
| 总请求 / QPS | 91287 / **3026** |
| 抢单成功 | 4000（14 秒内抢光）|
| 超抢（一单多人持有）| **0** |
| 抢单记录持久化率 | **100%**（91307/91307，dropped 0）|
| P50 / P95 / P99 / MAX | 231 / 444 / 726 / 1134 ms |

## 炸点实验（这个项目的说服力在这里）

四组故障注入实验，每组都有开关、有对照、有真实数据。详见 [docs/炸点复现手册.md](docs/炸点复现手册.md)。

| 实验 | 关掉什么 | 观测到什么 |
|---|---|---|
| 超抢 | DB 条件更新的两条谓词 | 80 张单被 2 个以上坐席同时「抢到」，额外认领 81 次 |
| Redis 回滚 | 回滚 + DB 强制失败 | 300 张单在 Redis 全被占、DB 全无人处理，整个池停摆 15 分钟 |
| 幂等 | 幂等闸 | 同一张单观测从 1 条变 40 条，证明幂等把重复压成一次执行 |
| SLA 惊群 | 分片 + 租约 | 3 实例重复扫 200 张单，空转 66.3%；开分片后空转 0 |

开关在 `module/ticket/grab/FaultSwitch.java`，默认全关，且**在 prod profile 下开着会拒绝启动**。

## 文档索引

| 文档 | 内容 |
|---|---|
| [docs/设计基线-工单抢单.md](docs/设计基线-工单抢单.md) | 需求决策表、模块拆分、接口清单 |
| [docs/设计文档-架构与ADR.md](docs/设计文档-架构与ADR.md) | 包结构、抢单六步链路、6 篇 ADR、已知限制 |
| [docs/压测报告.md](docs/压测报告.md) | 三轮迭代数据、四个真实缺陷、**这份报告不能证明什么** |
| [docs/炸点复现手册.md](docs/炸点复现手册.md) | 四组实验的开关、参数、数据、面试话术 |
| [docs/面试20问.md](docs/面试20问.md) | 21 个追问 + 每题的「答错的典型」 |

## 已知限制（不装）

| 限制 | 现状 |
|---|---|
| 数据权限 | 已实现：`@DataScope` + `DataPermissionInterceptor` 在 `ticket` 表上拼可见范围（抢单池所有人可见 + 部门子树内坐席名下的单 + 仅本人）。只覆盖工单查询，其它表没接 |
| 多租户 | 单库单表，靠 `tenant_id` 列逻辑隔离，没有物理分库 |
| 前端 | 只有一个抢单控制台页，建单 / 审批 / 通知都没有界面，走接口 |
| 坐席上下线 | `agent.state` 在 Lua 里参与判断，但没有接口切换在线/离线，坐席恒定在线 |
| 延迟消息 | `local` 实现是进程内定时器，重启丢任务、多实例不共享，靠 SLA 扫描兜底（最坏多等 60 秒）|
| RabbitMQ | 死信 TTL 精度 ±30 秒，不保证准点 |
| 分库分表 | 没做。当前数据量（5000 单 / 800 坐席）不需要，硬上属于过度设计 |

## 一次完整验证要跑什么

```bash
mvn -o test          # 31 个用例：状态机 7、抢单结果 4、批量写入 4、工单服务 9、导出 3、附件 4
mvn -o compile       # 94 个源文件（另 6 个测试类、3 个 Lua 脚本）
```

启动后至少冒烟这六项：`/actuator/health` → UP、`/index.html` → 200、登录拿 token、`GET /api/v1/tickets?status=2` 有数据、同一 `X-Request-Id` 抢两次都返回 `code:0` 但 DB 只落一条记录、
用 admin 与 agent1 各拉一次列表，`total` 不一样（数据权限生效）。
