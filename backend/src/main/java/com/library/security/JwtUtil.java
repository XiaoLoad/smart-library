package com.library.security;

import com.library.common.UserType;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具类
 */
@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expire-ms}")
    private long expireMs;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发 JWT（HS256）。
     * <p>
     * Claims 结构：subject=用户 ID，自定义 claim username/userType/tv（token 版本）；
     * 过期时间取配置 {@code jwt.expire-ms}。tv 与 users.token_version 不一致时旧 token 立即失效。
     *
     * @param userType     用户类型（1 教师 / 2 学生 / 3 管理员），见 {@link UserType}
     * @param tokenVersion token 版本（改密时自增）
     */
    public String generate(Long userId, String username, Integer userType, long tokenVersion) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("userType", userType)
                .claim("tv", tokenVersion)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expireMs))
                .signWith(key(), Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 验签并解析 Claims（过期/篡改的 token 抛 io.jsonwebtoken.JwtException）。
     */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
