# 企业工单池与坐席抢单系统 · 设计与决策记录

> 代码：`E:/JavaAIProject/approval-center`　实测规模：**main 91 个 Java 文件 + 6 个单测文件 / 3 个 Lua 脚本 / 5 个 Flyway 迁移 / 31 个单测用例全绿**。
> 本文只写**已经跑起来并被验证过**的东西。没做的部分明确标「未做」，不写进亮点。

## 一、这个系统到底解决什么问题

企业内部服务台的工单池。客户提工单 → 入池 → 坐席**抢单**（原子占有）→ 处理 → 提交审核 → 组长审批 → 关闭。

抢单在数学模型上和秒杀完全一致：**热点资源 + 原子扣减 + 防重复占有 + 每人并发上限**。区别只在外壳——商品换成工单，买家换成坐席，库存 1 而不是 100。

选它而不选电商交易系统，是因为电商的库存、SKU、优惠券、订单状态机全是烂大街的面试背诵题，而工单池的每个技术点都能对应到一条真实的业务约束（见下面第二节）。

## 二、业务约束 → 技术选择（每一条都有因果，不是堆技术）

| 业务约束 | 技术后果 |
|---|---|
| 800 个坐席同时点「抢」，一张单只能一个人拿到 | 必须有一道毫秒级、无锁的互斥闸 → Redis Lua `SET NX` |
| Redis 可能短暂不可用，但工单不能出现两个人同时处理 | 不能只信 Redis，DB 必须有条件更新兜底 → `UPDATE ... WHERE owner_id IS NULL` |
| 抢到之后可能不开工（人跑去吃饭了） | 15 分钟自动释放回池 → 延迟消息（RabbitMQ 死信 TTL）或本地定时器 + SLA 扫描兜底 |
| 一人最多同时处理 5 单 | 并发上限也要原子判，不能先查后改 → 上限判断写进同一个 Lua |
| 用户网络抖动会重试同一个请求 | 幂等键由客户端提供（`X-Request-Id`），服务端存**结果**而不是存锁 |
| 多实例部署时会重复扫同一批超时单 | 分片 + 租约，每实例只扫自己那一片 |
| 组长要审批退款类工单 | 一条最小审批流（`flow_def` / `flow_node` / `flow_instance` / `flow_task`） |

## 三、分层与模块（实测包结构）

```
com.flowgo
├── common/api       Result / ErrorCode / BusinessException / GlobalExceptionHandler / TraceContext / TraceIdFilter
├── config           MybatisPlusConfig / MyMetaObjectHandler / RedisConfig / RabbitConfig / AsyncConfig
│                    OpenApiConfig / WebMvcConfig / SchedulingConfig
├── security         JwtUtil / JwtAuthenticationFilter / UserPrincipal / CurrentUser / SecurityConfig
└── module
    ├── auth         登录、当前用户、登出
    ├── rbac         SysUser / SysRole(data_scope) / SysDept(path 冗余)
    ├── ticket       entity / mapper / service / controller / grab / cache / statemachine / sla / release / mq / dto
    ├── flow         审批流（定义、节点、实例、任务、业务回调）
    ├── notify       站内信 + WebSocket
    ├── attachment   本地磁盘附件（10MB 上限、sha256、路径越界防护）
    └── export       CSV 导出（UTF-8 BOM + RFC 4180）
```

## 四、抢单六步链路（这是全系统最该讲清楚的一段）

```
① 幂等快路径    grab:req:{requestId} 命中 → 直接返回上次的结果（不再执行任何逻辑）
② 短锁          grab:lock:{requestId} SETNX 10s 失败 → 返回 2005，不等待（等待会占住 Tomcat 线程）
③ 前置校验      工单存在 且 status==2 且 owner_id IS NULL
④ Lua 原子闸    state==1 → load<maxConcurrent → SET owner NX EX 900 → INCR load
⑤ DB 条件更新   UPDATE ticket SET owner_id=?, status=3, version=version+1
                WHERE id=? AND owner_id IS NULL AND status=2
⑥ 收尾          affected==0 → 回滚 Redis（走 release.lua，不是 DEL）；==1 → 记观测记录 + 写事件 + 挂 15 分钟释放定时器
```

**为什么第 ⑤ 步失败必须回滚 Redis 而不是简单 `DEL`**：`DEL` 只清占位、不减计数，那个坐席的 `load` 从此永久偏高，几次之后就被自己的计数挡在门外。回滚必须和占位一样是原子的，所以回滚也走 Lua（`release_ticket.lua` 先校验 `GET owner == 我这个 agentId` 才 `DEL + DECR`，防止 A 超时释放时误删 B 刚抢到的占位）。

## 五、六篇 ADR（每条都是「为什么不选另一个」）

### ADR-01　Redis 原子闸 + DB 条件更新，双闸而不是单闸

**问题**：一张工单只能有一个 owner，800 并发怎么保证。

- 只上 Redis：Redis 说占位成功，DB 写失败（连接池满、主从切换），结果 Redis 认为单有人了、DB 里 owner 还是空 —— 脏状态且没人处理。
- 只上 DB：`UPDATE ... WHERE owner_id IS NULL` 本身是正确的，但 800 个请求全部打到 MySQL，连接池（hikari 20）先垮，表现为接口超时而不是「抢不到」。
- **两闸都要**：Redis 挡掉 99% 的无效请求（毫秒级、不打 DB），DB 只处理真正通过 Redis 的那一小撮，并用条件更新做最终裁决。**DB 是唯一真相源。**

**验证**：压测 800 坐席 30 秒，`SELECT ticket_id FROM ticket_grab_record WHERE result=1 GROUP BY ticket_id HAVING COUNT(*)>1` = **0 行**（无超抢）。

### ADR-02　冲突时宁可「少卖」，绝不「超抢」

- 超抢 = 两个坐席同时处理一张单 → 客户收到两份不一致的回复，**业务上不可恢复**。
- 少卖 = 工单暂时没人抢到 → 对账任务扫出来重投回池，**可恢复**。
- 所以 Redis 与 DB 冲突时**以 DB 为准**，把 Redis 的占位回滚掉。这条决定了第 ⑤ 步 `affected==0` 的处理方式。

**验证**：见炸点实验 2 —— 把回滚关掉，300 张单在 Redis 里全被占、DB 里全部无人处理，15 分钟内谁也抢不到。这就是「不回滚」的真实代价。

### ADR-03　Redis 挂了直接拒绝，不做 DB 降级

第一反应是「降级走 DB，至少还能用」。但：

- 800 坐席 × 每秒数次的并发直冲 MySQL，DB 会在几秒内被打满，等于**把 Redis 的故障转移成数据库的故障**——从「抢单不可用」升级成「整个系统不可用」。
- 所以正确做法是**快速失败**：捕获 `DataAccessResourceFailureException`，返回明确的基础设施错误码（4003），把压力挡在 DB 之外。

面试里这一题要主动说出来：**能讲清「为什么不做降级」比「做了降级」更值钱**。

### ADR-04　15 分钟释放用延迟消息，不用扫表也不用 ZSet

三个方案对比：

| 方案 | 问题 |
|---|---|
| 定时扫表 | 200 万行 × 每 60 秒 × N 个实例，扫描成本随数据量线性放大 |
| Redis ZSet | 能做，但 Redis 已经承担抢单闸门（关键路径），不该再叠一份关键职责；而且演示不出 MQ 能力 |
| **MQ 延迟消息** | 抢单成功投一条 TTL=15min 的消息，过期进死信队列被消费 → 到点才处理，零扫描 |

**精度必须说实话**：RabbitMQ 死信 TTL 的实际触发精度是「至少 TTL」，实测偏差在 **±30 秒**量级，不要吹精确到秒。

**另外做了本地实现**：`ReleaseScheduler` 是接口，`RabbitReleaseScheduler` 用 MQ，`LocalReleaseScheduler` 用单线程 `ScheduledExecutorService`，靠配置 `app.release.broker` 切换。本地实现有两条真实差距——重启丢任务、多实例不共享——**都由 SLA 扫描兜底**（最坏 15 分 60 秒）。这样开发机没有 RabbitMQ 也能把主链路跑通，而不是被一个次要依赖卡住启动。

### ADR-05　幂等存「结果」而不是存「锁」

常见写法是用 `SETNX` 加锁，请求处理完再释放锁。问题：如果客户端重试发生在第一次处理**完成之后**，锁已经释放，重试会再执行一遍——幂等根本没生效，只是防了并发。

所以这里存的是**结果**：`grab:req:{requestId}` → 结果码，TTL 60 秒。

- 后果一：重试**必然**拿到和第一次一致的答案（成功就是成功，失败就是失败），这才是幂等。
- 后果二：`X-Request-Id` 必须是客户端提供的必填头。如果服务端自己生成，客户端重试时服务端会生成新键，幂等永远不生效但看起来一切正常——所以缺这个头直接返回 2010，而不是「没传就当新请求」。

**验证**：炸点实验 3 —— 同一个 requestId 并发 40 次，客户端拿到 38 个成功码 + 2 个「已被抢」，但 DB 里**只有 1 行**记录。关掉幂等后同样 40 次请求在 DB 里留下 **40 行**。

### ADR-06　数据权限用注解 + 拦截器，不做全局过滤

**问题**：`sys_role.data_scope` 有四档（1 仅本人 / 2 本部门 / 3 本部门及下级 / 4 全部），怎么让它生效？

**被否掉的方案**：

| 方案 | 为什么否掉 |
|---|---|
| 全局拦截所有 SELECT | 登录查用户、定时任务查坐席、流程解析审批人这些路径都会被卷进去。它们跑在没有当前用户（或当前用户与查询目标无关）的上下文里，全局过滤只会让系统在定时任务里莫名其妙查不到数据 |
| 在每个 Service 方法里手写 `if (scope == ...)` 拼条件 | 拼漏一处就是越权，而越权代码不会报错。靠人自觉的方案在评审里过不去 |
| 只在前端过滤 | 前端过滤等于没过滤 |

**选的方案**：方法上标 `@DataScope`，Aspect 解析当前用户的角色范围 → 展开部门子树 → 放 ThreadLocal；`DataPermissionInterceptor` 在**只有 `ticket` 表**上拼可见范围。代价是每个要过滤的方法都得记得标注解——所以只在两个入口挂了：`TicketService.page` 与 `TicketService.detail`。挂在 Service 而不是 Controller，是为了让定时任务、其它模块调用这些入口时也绕不过去。

**可见范围公式**（`DataScopeHandler.buildVisibility`）：

```sql
(owner_id IS NULL                                          -- 抢单池，所有人可见
 OR owner_id IN (SELECT a.id FROM agent a
                 JOIN sys_user u ON u.id = a.user_id
                 WHERE u.dept_id IN (...))                 -- 部门子树内的坐席
 OR owner_id IN (SELECT a.id FROM agent a WHERE a.user_id = ?))  -- 仅本人档
```

**两个容易写错的点**：

- **整段自带括号**。拦截器是把这段用 `AND` 拼到已有 where 上的，不带括号时 `a = 1 AND b OR c OR d` 会因为 `OR` 优先级低而漏掉左边的条件。
- **拦截器必须排在分页之前**。分页插件基于当前 SQL 文本再生成 count，顺序颠倒会得到「列表 3 条、total 5000」——不报错，翻到第二页才发现（见问题台账 T11）。

**fail-closed**：解析不出范围时抛 `FORBIDDEN`，不是返回全量。查详情越权返回 `NOT_FOUND` 而不是 `FORBIDDEN`——区分「不存在」和「无权看」等于提供一个枚举探测器。

**验证**：admin(4) total=10 / leader(3, 部门 3) total=9 / agent1(1) 看自己的单 200、看别人的单 `2002 工单不存在` / leader 看部门 3 坐席的单 200、看部门 1 的单 `2002`。
## 六、四个「刻意这么写」的实现细节

### 1. 抢单失败用枚举返回值，不用异常

`GrabResult` 是枚举（SUCCESS / ALREADY_TAKEN / OVER_LIMIT / AGENT_NOT_READY / TICKET_NOT_GRABBABLE / DB_REJECTED / MISMATCH ...），不是抛 `BusinessException`。原因：800 抢 50，**750 次失败是预期业务结果**，用异常就是 750 × N 次填栈，压测数据会被 GC 污染。

对应地，Controller 对抢单失败返回 **HTTP 200 + 业务码**，不用 4xx/5xx——否则监控会把正常的业务失败误报成故障告警。

### 2. 观测记录不能丢，但也不能拖慢主链路

每次抢单都要落一条 `ticket_grab_record`（成功要记，**失败更要记**，否则无法证明超抢实验）。第一版用线程池单条 `INSERT`，实测丢数据（见问题台账 T3）。

改成 `GrabRecordWriter`：内存队列（容量 20 万）+ 每 200ms 批量 `INSERT ... VALUES (...),(...)`，500 条一批。队列满时计数并 warn（`GrabRecordMetrics`），不静默丢。实测持久化率从 **44.46% → 100%**。

### 3. 两个线程池必须隔离

`grabRecordExecutor`（4/16/2000，丢弃策略带计数）与 `notifyExecutor`（2/8/5000，CallerRuns）。合成一个池的后果：WebSocket 推送积压 → 队列满 → 抢单记录写入被堵 → 连带占住请求线程 → 全站假死。**非关键路径的积压不能传染给关键路径。**

### 4. `@Scheduled` 必须自己配调度器

项目开了 `@EnableWebSocketMessageBroker`，Spring 会自动注册 `messageBrokerTaskScheduler`，而 `@Scheduled` 默认复用它。实测线程名是 `[MessageBroker-9]`——意味着 WebSocket 推送和 SLA 扫描在抢同一批线程。已加 `SchedulingConfig`（独立 4 线程调度器，线程前缀 `flowgo-sched-`）。

## 七、已知限制（不写进简历，但面试被问到要能承认）

| 限制 | 说明 |
|---|---|
| 单库分表未做 | 只做了 `tenant_id` 列 + 按租户路由的预留，**没有真正分库分表**。200 万行单表完全撑得住，硬上分片是过度设计 |
| 未做物理多租户 | 数据隔离靠 `tenant_id` + 应用层过滤，不是独立库/独立 schema |
| 自研锁没有 watchdog | `grab:lock` 固定 10 秒 TTL，不做续期。因为锁的持有时间就是一次 Lua + 一条 UPDATE，远小于 10 秒；做续期反而引入复杂度 |
| 无分布式追踪 | 只有 `X-Trace-Id` 贯穿日志，没接 SkyWalking / OpenTelemetry |
| 前端只有一个控制台页 | 零构建静态页（登录 / 拉列表 / 抢单 / 连点测幂等 / 3 坐席同抢），不是完整后台 |
| 审批流只有一条链路 | `TICKET_REFUND` 一级审批，没做会签/或签之外的复杂编排（`sign_type` 字段留了，会签逻辑实现了但只有单节点） |
| 数据权限只覆盖工单查询 | 拦截器只看 `ticket` 表。用户列表、操作日志等其它表没接 `@DataScope` |
| 坐席没有上下线接口 | Lua 里判断 `agent.state == '1'`，但没有接口能把它改成 0，所以坐席恒定在线，「未就绪」这条分支在压测里永远命中 0 次 |

## 八、验证方式（任何人可以复跑）

```bash
# 1. 单测（31 例）
mvn -B -Dmaven.repo.local=E:/JavaAIProject/.m2repo -o test

# 2. 起服务（本机 MySQL 3306 / Redis 6379，不需要 Docker）
mvn -B -Dmaven.repo.local=E:/JavaAIProject/.m2repo -o spring-boot:run \
    -Dspring-boot.run.profiles=load3 -Dspring-boot.run.arguments=--server.port=8110

# 3. 打开控制台
#    http://127.0.0.1:8110/index.html   账号 agent1 / 123456

# 4. 压测（800 坐席 30 秒）
java -Dfile.encoding=UTF-8 -cp "target/classes;$(cat target/cp.txt)" \
    com.flowgo.tools.GrabLoadTest --base=http://127.0.0.1:8110 \
    --secret=<jwt 密钥> --agents=800 --duration=30 --min-id=1 --max-id=5000
```

跨实例对账与幂等验证脚本：`scripts/check-owner-drift.sh`、`scripts/idempotent-dup.sh`。
