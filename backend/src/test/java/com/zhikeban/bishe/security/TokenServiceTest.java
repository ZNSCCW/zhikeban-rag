package com.zhikeban.bishe.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * `TokenService` 单测——签发 / 反查 / 吊销 / **过期**（进程内记忆表 + 不透明 UUID）。
 * ★ 边界如实记录：进程重启即失效、多实例不共享，这不是"分布式会话"。
 */
class TokenServiceTest {

    private final TokenService service = new TokenService(720);

    @Test
    void issuedTokenIsOpaqueUuidWithoutDashes() {
        String token = service.issue(7L);

        assertThat(token).hasSize(32).doesNotContain("-");
        assertThat(service.resolve(token)).contains(7L);
        assertThat(service.ttlSeconds()).isEqualTo(720 * 60);
    }

    @Test
    void everyIssueProducesADistinctToken() {
        String a = service.issue(7L);
        String b = service.issue(7L);

        assertThat(a).isNotEqualTo(b);
        assertThat(service.resolve(a)).contains(7L);
        assertThat(service.resolve(b)).contains(7L);
        assertThat(service.size()).isEqualTo(2);
    }

    @Test
    void unknownOrBlankTokensResolveToEmpty() {
        assertThat(service.resolve(null)).isEmpty();
        assertThat(service.resolve("")).isEmpty();
        assertThat(service.resolve("   ")).isEmpty();
        assertThat(service.resolve("不存在")).isEmpty();
        assertThat(service.resolve("x")).isEqualTo(Optional.empty());
    }

    @Test
    void revokeRemovesTheTokenAndIsHonestAboutWhetherItExisted() {
        String token = service.issue(1L);

        assertThat(service.revoke(token)).isTrue();
        assertThat(service.resolve(token)).isEmpty();
        assertThat(service.revoke(token)).isFalse();
        assertThat(service.revoke(null)).isFalse();
        assertThat(service.revoke("  ")).isFalse();
    }

    /** ★ 本轮补的能力：令牌必须有有效期（否则泄露即永久）。 */
    @Test
    void expiredTokenIsNoLongerResolvable() throws Exception {
        TokenService shortLived = new TokenService(Duration.ofMillis(40));
        String token = shortLived.issue(9L);

        assertThat(shortLived.resolve(token)).contains(9L);
        Thread.sleep(80);
        assertThat(shortLived.resolve(token)).isEmpty();
        assertThat(shortLived.size()).isZero();
    }

    @Test
    void nonPositiveTtlFallsBackToTwelveHours() {
        TokenService fallback = new TokenService(Duration.ZERO);
        assertThat(fallback.ttlSeconds()).isEqualTo(Duration.ofHours(12).toSeconds());
    }
}
