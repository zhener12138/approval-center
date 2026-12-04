package com.flowgo.module.rbac.scope;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记一次业务查询要受数据权限（{@code sys_role.data_scope}）约束。
 *
 * <p><b>为什么是注解而不是「所有查询自动过滤」</b>：全局生效的过滤会在不该生效的地方生效——
 * 登录时按 username 查用户、定时任务按 id 查坐席、对账扫全表、抢单按 id 查工单，
 * 这些一旦套上「只能看权限范围内的行」，表现是「偶发查不到数据」，而且日志里看不出原因。
 * 数据权限是业务语义，不是传输层装饰，所以让它显式声明。
 *
 * <p><b>为什么挂在 Service 方法而不是 Mapper 方法上</b>：挂在 Mapper 上要额外维护一张
 * 「哪个 statement id 受约束」的注册表，而 {@code BaseMapper.selectPage} 是继承来的方法，
 * 每个 Mapper 的 statement id 都是动态拼的，注册表会随重构悄悄失配且不报错。
 * 挂在业务方法上，语义就是「这段业务执行期间发出的查询都受约束」，
 * 而且漏写时 review 一眼能看出列表接口没有这个注解。
 *
 * <p><b>边界</b>：它只约束本线程、本次调用期间的查询。异步线程与定时任务天然不受影响——
 * 那也是对的，后台任务本来就没有「当前用户」。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DataScope {
}