package com.qqmu.jargus.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.net.InetAddress;

/**
 * 客户端 IP 解析（仅用于登录失败限流）。
 *
 * <p>只有直连 peer 本身是受信代理时才读取 {@code X-Forwarded-For}/{@code X-Real-IP}；
 * 不受信来源伪造的转发头一律忽略。网关头认证的信任判断不使用本类。
 */
@Component
@RequiredArgsConstructor
public class ClientIpResolver {

    private final TrustedProxyMatcher trustedProxyMatcher;

    public String resolve(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (peer == null || peer.isBlank()) {
            return "";
        }
        if (!trustedProxyMatcher.isTrusted(peer)) {
            return peer;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            // 取最右侧的合法地址：nginx 的 $proxy_add_x_forwarded_for 是把真实客户端
            // 追加在末尾，最左值可能是客户端自己伪造的，用它做限流 key 可被无限绕过
            String[] parts = forwardedFor.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = canonical(parts[i].trim());
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        String realIp = canonical(request.getHeader("X-Real-IP"));
        return realIp != null ? realIp : peer;
    }

    /**
     * 合法 IP 归一成标准文本（IPv4-mapped IPv6 转 IPv4），
     * 避免 {@code ::ffff:1.2.3.4} 与 {@code 1.2.3.4} 被算成两个限流 key。
     */
    private static String canonical(String value) {
        InetAddress address = TrustedProxyMatcher.parseIp(value);
        return address == null ? null : address.getHostAddress();
    }
}
