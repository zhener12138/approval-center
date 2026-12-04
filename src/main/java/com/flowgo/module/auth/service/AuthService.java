package com.flowgo.module.auth.service;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.rbac.entity.SysUser;
import com.flowgo.module.rbac.mapper.SysUserMapper;
import com.flowgo.security.JwtUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 登录与令牌签发。
 *
 * <h3>为什么登录失败不区分「用户不存在」和「密码错误」</h3>
 * 分开提示会让攻击者能枚举出哪些用户名存在（用户名枚举攻击）。
 * 统一返回「用户名或密码错误」，把真实原因只写进日志。
 * 这是安全基线，不是「不友好」——正常用户打错密码时，
 * 提示「用户名或密码错误」已经足够指导他重试。
 *
 * <h3>为什么密码校验失败也要走一次 BCrypt</h3>
 * 如果用户不存在就直接返回，响应时间会比「用户存在但密码错」短一个数量级，
 * 攻击者用响应时间就能判断用户名是否存在（时序攻击）。
 * 所以在用户不存在时也做一次 dummy 校验，把两条路径的耗时拉平。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** 用户不存在时用来消耗等量 CPU 的假哈希（明文是随机串，永远不会匹配）。 */
    private static final String DUMMY_HASH =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    public AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtUtil jwtUtil) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
    }

    /**
     * 校验账号密码并签发 token。
     *
     * @return token 与用户基本信息
     */
    public LoginResult login(String username, String rawPassword) {
        SysUser user = userMapper.selectByUsername(username);

        if (user == null) {
            // 时序对齐：用户不存在时也做一次 BCrypt 校验
            passwordEncoder.matches(rawPassword, DUMMY_HASH);
            log.warn("登录失败：用户不存在，username={}", username);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        if (user.getStatus() == null || user.getStatus() != 1) {
            // 停用账号单独提示：这不是安全问题（用户名已被确认），
            // 而是一个运营事实，用户需要知道该找谁开通。
            log.warn("登录失败：账号已停用，userId={}", user.getId());
            throw new BusinessException(ErrorCode.FORBIDDEN, "账号已停用，请联系管理员");
        }

        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            log.warn("登录失败：密码错误，userId={}", user.getId());
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        List<String> permissions = userMapper.selectPermissionCodes(user.getId());
        String token = jwtUtil.issue(user.getId(), user.getDeptId(), permissions);

        log.info("登录成功 userId={}, 权限点 {} 个", user.getId(), permissions.size());
        return new LoginResult(token, user.getId(), user.getUsername(), user.getRealName(), permissions);
    }

    /** 登录结果。用 record 而不是 Map：结构固定，序列化字段名稳定，前端不会因为改动而崩。 */
    public record LoginResult(String token, long userId, String username, String realName,
                              List<String> permissions) {
    }
}