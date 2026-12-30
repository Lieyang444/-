package com.myfirstproject.backend.common;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 客户端键的唯一口径（harden-backend-for-public-launch R2，体检 H-2）：<b>连接源地址</b>，原样返回。
 *
 * <p>业务代码不再自拆转发头首段——那等于让请求自己挑限流桶：任何客户端发一个随机
 * 首段就能给每个匿名桶发一枚新钥匙（H-2 的成因，也是桶表无界增长的 M-9 根因）。
 *
 * <p>转发地址并非被丢弃，而是<b>换了采信人</b>：容器（Tomcat {@code RemoteIpValve}，
 * 基线 yml 的 {@code forward-headers-strategy: native}）只在 socket 对端落在受信网段
 * （默认回环 + RFC1918，prod 可用 {@code TRUSTED_PROXIES} 覆盖）时才改写 remoteAddr。
 * 于是文档化的"生产 BFF 与后端同机"拓扑照常按真实客户端分桶，而公网直连者伪造的头直接失效。
 */
public final class ClientIp {

    private ClientIp() {
    }

    /** 限流/风控/PV 匿名 hash 的客户端键。要改口径只改这一处。 */
    public static String of(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
