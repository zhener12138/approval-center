package com.flowgo.module.rbac.scope;

import com.baomidou.mybatisplus.extension.plugins.handler.MultiDataPermissionHandler;
import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 把数据权限翻译成 SQL 片段，交给 MyBatis-Plus 的 DataPermissionInterceptor 拼进 where。
 *
 * <p><b>它只处理 ticket 表</b>。原因不是懒，是 {@code ticket} 上没有 dept_id——
 * 组织维度要经由 {@code agent.user_id → sys_user.dept_id} 这一跳才能落到工单上。
 * 别的表要么不在这条链路上，要么本来就该按主键精确取（抢单按 id 查工单），
 * 对它们加过滤只会制造「偶发查不到」。
 *
 * <p><b>可见性规则</b>（非「全部」角色）：
 * <ol>
 *   <li>没有认领人的单（抢单池）对所有人可见——不然坐席看不到待抢单，系统直接不可用；</li>
 *   <li>再加上权限范围内坐席名下的单；</li>
 *   <li>「仅本人」范围额外包含「我自己作为坐席名下的单」。</li>
 * </ol>
 *
 * <p>整段用括号包住：{@code AndExpression} 会把原 where 和这段拼成 {@code A AND B}，
 * 如果这里返回 {@code a OR b} 而没括号，最终会变成 {@code A AND a OR b}，
 * 语义从「满足 A 且满足可见性」变成「满足 A 且 a，或者干脆 b」——权限直接漏掉。
 */
@Component
public class DataScopeHandler implements MultiDataPermissionHandler {

    private static final Logger log = LoggerFactory.getLogger(DataScopeHandler.class);

    /** 只有这张表需要数据权限。 */
    private static final String TABLE = "ticket";

    @Override
    public Expression getSqlSegment(Table table, Expression where, String mappedStatementId) {
        DataScopeContext ctx = DataScopeHolder.current();
        if (ctx == null) {
            // 没有 @DataScope 标记：这次查询不受约束（登录、定时任务、抢单按 id 取单都走这里）
            return null;
        }
        if (table == null || table.getName() == null || !TABLE.equalsIgnoreCase(table.getName())) {
            return null;
        }
        if (ctx.all()) {
            return null;
        }
        if (ctx.unresolvable()) {
            // 解析不出范围时不能「不过滤」，那等于把权限表配置错误变成数据泄露
            throw new BusinessException(ErrorCode.FORBIDDEN, "无法确定当前账号的数据权限范围");
        }
        String sql = buildVisibility(ctx, table);
        try {
            return CCJSqlParserUtil.parseCondExpression(sql);
        } catch (Exception ex) {
            log.error("数据权限 SQL 片段解析失败 sql={}", sql, ex);
            throw new BusinessException(ErrorCode.FORBIDDEN, "数据权限规则异常，已拒绝本次查询");
        }
    }

    private String buildVisibility(DataScopeContext ctx, Table table) {
        String p = table.getAlias() == null ? "" : table.getAlias().getName() + ".";
        StringBuilder sb = new StringBuilder("(");
        sb.append(p).append("owner_id IS NULL");
        if (ctx.needDept() && ctx.deptIds() != null && !ctx.deptIds().isEmpty()) {
            sb.append(" OR ").append(p).append("owner_id IN (")
              .append("SELECT a.id FROM agent a JOIN sys_user u ON u.id = a.user_id WHERE u.dept_id IN (")
              .append(joinIds(ctx.deptIds()))
              .append("))");
        }
        if (ctx.self()) {
            sb.append(" OR ").append(p).append("owner_id IN (")
              .append("SELECT a.id FROM agent a WHERE a.user_id = ").append(ctx.userId())
              .append(")");
        }
        sb.append(")");
        return sb.toString();
    }

    private String joinIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}