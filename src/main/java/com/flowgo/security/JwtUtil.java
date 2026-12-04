package com.flowgo.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * JWT 签发与校验（HS256）。
 *
 * <p><b>启动即校验密钥长度</b>：HS256 的密钥短于 256 bit 时 jjwt 会在第一次签发的
 * 运行期抛 WeakKeyException——那时候服务已经起来了，问题留到了线上。
 * 这里改成 {@link PostConstruct} 里失败，让配置错误在启动阶段就炸，
 * 而不是在第一个用户登录时炸。
 *
 * <p><b>claims 里放权限点</b>：放权限而不是让每次请求回查数据库，是为了省掉
 * 每个请求一次 RBAC 联表查询。代价是权限变更后要等 token 过期才生效——
 * 这个代价可以接受，因为审批权限不会秒级变更；真要立即生效，可以加一个
 * "token 版本号"字段，改权限时递增，这里比对版本号即可（见 ADR-004）。
 */
@Component
public class JwtUtil {

    private static final Logger log = LoggerFactory.getLogger(JwtUtil.class);
    private static final String CLAIM_UID = "uid";
    private static final String CLAIM_DEPT = "dept";
    private static final String CLAIM_PERMS = "perms";

    private final String secret;
    private final long accessTtlSeconds;
    private SecretKey key;

    public JwtUtil(@Value("${app.jwt.secret}") String secret,
                   @Value("${app.jwt.access-ttl-seconds}") long accessTtlSeconds) {
        this.secret = secret;
        this.accessTtlSeconds = accessTtlSeconds;
    }

    @PostConstruct
    void init() {
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException(
                    "app.jwt.secret 至少需要 32 字节（当前 " + bytes.length + " 字节）。"
                            + "HS256 密钥过短会削弱签名强度，这里在启动阶段直接拒绝。");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        log.info("JWT 初始化完成，access token 有效期 {} 秒", accessTtlSeconds);
    }

    public String issue(long userId, long deptId, List<String> permissions) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(CLAIM_UID, userId)
                .claim(CLAIM_DEPT, deptId)
                .claim(CLAIM_PERMS, permissions)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(accessTtlSeconds)))
                .signWith(key)
                .compact();
    }

    /**
     * 解析并校验签名与过期时间。
     *
     * @return 解析成功的 claims；任何异常（签名错、过期、格式错）都返回 null，
     *         由调用方决定是 401 还是放行匿名接口。这里不抛异常是为了让过滤器
     *         保持"只做认证尝试，不做授权裁决"的单一职责。
     */
    public Claims parseOrNull(String token) {
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("token rejected: {}", ex.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public List<String> permissionsOf(Claims claims) {
        Object raw = claims.get(CLAIM_PERMS);
        return raw instanceof List<?> list ? (List<String>) list : List.of();
    }
}
