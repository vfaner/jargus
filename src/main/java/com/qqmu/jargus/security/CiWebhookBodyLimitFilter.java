package com.qqmu.jargus.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qqmu.jargus.dto.Result;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * CI Webhook 请求体大小上限。
 *
 * <p>Webhook 是公开接口，控制器用 {@code @RequestBody byte[]} 接收原始字节后再验签，
 * 匿名请求可以直接把整个 body 读进堆内存；Spring 的上传大小限制只管 multipart，
 * 管不到原始 JSON。这里在进入控制器前按 Content-Length 直接拒绝超大请求。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
public class CiWebhookBodyLimitFilter extends OncePerRequestFilter {

    /** 正常 webhook payload 远小于 1MB；留 10 倍余量。 */
    static final long MAX_BODY_BYTES = 10L * 1024 * 1024;

    private final ObjectMapper objectMapper;

    public CiWebhookBodyLimitFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/ci/webhook/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > MAX_BODY_BYTES) {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(objectMapper.writeValueAsString(
                    Result.error(413, "请求体超过 10MB 上限")));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
