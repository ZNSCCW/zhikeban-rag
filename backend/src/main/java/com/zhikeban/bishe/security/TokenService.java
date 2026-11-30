package com.zhikeban.bishe.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 令牌服务：登录签发、请求鉴权反查、登出吊销。
 *
 * <p>★★ 设计口径（**如实交代，不夸大**）：令牌是**进程内记忆表**（{@link ConcurrentHashMap}）
 * ＋不透明 UUID，**不是 JWT，也不落 Redis**。取舍：不引新依赖、不改变部署形态；
 * 代价是**进程重启后全员掉线、多实例不共享**。
 *
 * <p>★★ 本轮补的是**过期**：每个令牌带 {@code expiresAt}，默认 12 小时
 * （{@code zhikeban.auth.token-ttl-minutes}）。没有过期时间的令牌等于"签发即永久"，
 * 泄露后无法自然失效。过期采用**惰性清理 + 签发时按需清扫**，不另起线程。
 *
 * <p>★ 这张表对内存有上界风险：每用户每次登录一条，默认只在超过 {@value #PURGE_THRESHOLD} 条时清扫过期项。
 * 生产应换成 Redis（带 TTL）——这一点写进 README 的"已知边界"。
 */
@Service
public class TokenService {

    /** 超过这个条数时顺手清扫过期令牌（避免无界增长）。 */
    private static final int PURGE_THRESHOLD = 1024;

    private final Map<String, Entry> tokenToUser = new ConcurrentHashMap<>();
    private final Duration ttl;

    @Autowired
    public TokenService(@Value("${zhikeban.auth.token-ttl-minutes:720}") long ttlMinutes) {
        this(Duration.ofMinutes(Math.max(1L, ttlMinutes)));
    }

    /** 测试用：直接指定有效时长（可为毫秒级，便于验证过期）。 */
    TokenService(Duration ttl) {
        this.ttl = ttl == null || ttl.isZero() || ttl.isNegative() ? Duration.ofHours(12) : ttl;
    }

    /** 签发新令牌。 */
    public String issue(Long userId) {
        purgeIfCrowded();
        String token = UUID.randomUUID().toString().replace("-", "");
        tokenToUser.put(token, new Entry(userId, Instant.now().plus(ttl)));
        return token;
    }

    /** 反查令牌对应的用户 id（不存在 / 已过期都返回空）。 */
    public Optional<Long> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Entry entry = tokenToUser.get(token);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.isExpired(Instant.now())) {
            tokenToUser.remove(token);
            return Optional.empty();
        }
        return Optional.of(entry.userId());
    }

    /** 登出：吊销令牌。返回是否真的吊销了一个存在的令牌。 */
    public boolean revoke(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return tokenToUser.remove(token) != null;
    }

    /** 当前有效令牌条数（自检 / 测试用）。 */
    public int size() {
        return tokenToUser.size();
    }

    /** 令牌有效期（秒），供登录响应展示。 */
    public long ttlSeconds() {
        return ttl.toSeconds();
    }

    private void purgeIfCrowded() {
        if (tokenToUser.size() < PURGE_THRESHOLD) {
            return;
        }
        Instant now = Instant.now();
        tokenToUser.entrySet().removeIf(e -> e.getValue().isExpired(now));
    }

    /** 令牌 → 用户 + 到期时刻。 */
    private record Entry(Long userId, Instant expiresAt) {

        boolean isExpired(Instant now) {
            return !expiresAt.isAfter(now);
        }
    }
}
