package com.qqmu.jargus.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.function.Supplier;

/**
 * CI Webhook 地址基准解析。
 *
 * <p>优先级：
 * <ol>
 *   <li>显式配置 {@code app.webhook-base-url} / {@code APP_WEBHOOK_BASE_URL}（非空且不是 auto）；</li>
 *   <li>当前请求的 Host（管理员从 192.168.x.x 打开页面，就用这个地址，避免多网卡选错）；</li>
 *   <li>启动时探测的本机 IPv4（回环地址被排除）；</li>
 *   <li>兜底 {@code http://localhost:<port>} 并打警告（容器环境属于这种情况）。</li>
 * </ol>
 */
@Slf4j
@Component
public class WebhookUrlResolver {

    private static final String WEBHOOK_PATH = "/api/ci/webhook/";

    private final String configured;
    private final int serverPort;
    private final Supplier<String> ipDetector;

    /** 自动探测结果缓存；探测失败不缓存，便于网络就绪后重试。 */
    private volatile String autoBase;

    // 类里有两个构造器（测试用的包级构造器），必须显式告诉 Spring 用哪一个
    @org.springframework.beans.factory.annotation.Autowired
    public WebhookUrlResolver(@Value("${app.webhook-base-url:}") String configured,
                              @Value("${server.port:8080}") int serverPort) {
        this(configured, serverPort, NetworkAddressResolver::detectIpv4);
    }

    /** 供测试注入探测器。 */
    WebhookUrlResolver(String configured, int serverPort, Supplier<String> ipDetector) {
        this.configured = configured;
        this.serverPort = serverPort;
        this.ipDetector = ipDetector;
    }

    /**
     * 生成基础地址（含协议和端口）。
     *
     * @param requestHost 当前请求的 Host 头，后台线程/回调场景传 null
     * @param secure      当前请求是否 HTTPS
     */
    public String resolveBase(String requestHost, boolean secure) {
        String explicit = normalizeConfigured(configured);
        if (explicit != null) {
            return explicit;
        }
        String host = usableRequestHost(requestHost);
        if (host != null) {
            return (secure ? "https://" : "http://") + host;
        }
        String auto = autoBase();
        if (auto != null) {
            return auto;
        }
        log.warn("无法自动推断本机对外地址，CI Webhook 仍使用 localhost；"
                + "容器部署或宿主无局域网地址时请显式设置 APP_WEBHOOK_BASE_URL");
        return "http://localhost:" + serverPort;
    }

    /**
     * 列表/详情展示时，库里存的是 localhost 而当前是真实地址访问，则按当前 Host 展示；
     * 已存真实地址（如显式配置的域名）保持不变。
     */
    public String preferRequestHost(String storedUrl, String requestHost, boolean secure) {
        if (storedUrl == null || storedUrl.isBlank()) {
            return storedUrl;
        }
        String host = usableRequestHost(requestHost);
        if (host == null) {
            return storedUrl;
        }
        String storedHost = hostOf(storedUrl);
        if (storedHost != null && !isLoopbackHost(storedHost)) {
            return storedUrl;
        }
        int pathIndex = storedUrl.indexOf(WEBHOOK_PATH);
        String path = pathIndex >= 0 ? storedUrl.substring(pathIndex) : storedUrl;
        return (secure ? "https://" : "http://") + host + path;
    }

    private String autoBase() {
        String cached = autoBase;
        if (cached != null) {
            return cached;
        }
        if (NetworkAddressResolver.inContainer()) {
            log.warn("检测到容器环境：不会使用容器内网 IP 作为 Webhook 地址，"
                    + "请通过环境变量 APP_WEBHOOK_BASE_URL 指定宿主机对外地址");
            return null;
        }
        String ip;
        try {
            ip = ipDetector.get();
        } catch (RuntimeException e) {
            log.debug("探测本机 IPv4 失败: {}", e.toString());
            return null;
        }
        if (ip == null || ip.isBlank()) {
            return null;
        }
        String base = "http://" + ip + ":" + serverPort;
        autoBase = base;
        log.info("CI Webhook 地址基准自动取本机 IPv4: {}", base);
        return base;
    }

    /** 反向代理终止 TLS 时 request.isSecure() 为 false，按 X-Forwarded-Proto 补齐 https。 */
    public static boolean isSecureRequest(boolean requestSecure, String forwardedProto) {
        return requestSecure
                || "https".equalsIgnoreCase(forwardedProto == null ? "" : forwardedProto.trim());
    }

    /** 是否配置了显式基础地址（显式配置时编辑保存应以配置为准）。 */
    public boolean hasExplicitBase() {
        return normalizeConfigured(configured) != null;
    }

    /** URL 的主机是否为回环地址（localhost/127.x/::1）；解析失败按回环处理，允许被改写。 */
    public boolean isLoopbackUrl(String url) {
        if (url == null || url.isBlank()) {
            return true;
        }
        String host = hostOf(url);
        return host == null || isLoopbackHost(host);
    }

    private static String normalizeConfigured(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        if (v.isEmpty() || "auto".equalsIgnoreCase(v)) {
            return null;
        }
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    private static String usableRequestHost(String host) {
        if (host == null) {
            return null;
        }
        String h = host.trim();
        if (h.isEmpty() || !h.matches("[A-Za-z0-9._:\\[\\]-]+")) {
            return null;
        }
        String bare = h.startsWith("[") && h.contains("]")
                ? h.substring(1, h.indexOf(']'))
                : (h.contains(":") ? h.substring(0, h.lastIndexOf(':')) : h);
        return isLoopbackHost(bare) ? null : h;
    }

    private static String hostOf(String url) {
        try {
            String normalized = url.contains("://") ? url : "http://" + url;
            return URI.create(normalized).getHost();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isLoopbackHost(String host) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase();
        return h.equals("localhost") || h.equals("::1") || h.equals("[::1]")
                || h.equals("0.0.0.0") || h.startsWith("127.");
    }
}
