package com.myfirstproject.backend.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 客户端键的唯一口径（harden-backend-for-public-launch R2，体检 H-2）。
 *
 * <p>业务层<b>只</b>问连接源地址：转发头能不能被采信是容器（Tomcat RemoteIpValve + 受信网段）的判定，
 * 不是每个控制器自己拆首段的判定——后者等于让请求自己挑限流桶。
 * 这里用 {@link MockHttpServletRequest} 直调（连接源不过阀），正是 R2 S2.1 的判据面。
 */
class ClientIpTest {

    @Test
    @DisplayName("S2.1 带满三种转发头也不改键：业务代码换头换不出额度")
    void forwardingHeadersNeverChangeTheKey() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.7");
        req.addHeader("X-Forwarded-For", "203.0.113.1, 70.41.3.18, 150.172.238.178");
        req.addHeader("X-Real-IP", "203.0.113.2");
        req.addHeader("Forwarded", "for=203.0.113.3");

        assertThat(ClientIp.of(req)).isEqualTo("198.51.100.7");
    }

    @Test
    @DisplayName("无转发头时原样返回连接源地址（不发明伪值，account 3.1 灰带口径不变）")
    void plainConnectionAddressPassthrough() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("2001:db8::42");

        assertThat(ClientIp.of(req)).isEqualTo("2001:db8::42");
    }

    @Test
    @DisplayName("空的 XFF（只有逗号空格）也影响不到结果——顺带钉住「不拆首段」这件事")
    void blankForwardingHeaderChangesNothing() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("x-forwarded-for", " , ");

        assertThat(ClientIp.of(req)).isEqualTo("127.0.0.1");
    }
}
