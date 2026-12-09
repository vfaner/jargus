package com.qqmu.jargus.util;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 挑选本机对外 IPv4，用于自动生成 CI Webhook 地址。
 *
 * <p>规则：跳过回环、链路本地（169.254）与常见虚拟网卡；私有网段优先，
 * 顺序为 192.168.* &gt; 10.* &gt; 172.16–31.* &gt; 其他。容器环境下不自动选
 * 容器内网 IP（172.17.x 从宿主机/局域网不可达），由调用方回退并提示显式配置。
 */
public final class NetworkAddressResolver {

    private static final Pattern VIRTUAL_IF = Pattern.compile(
            "^(lo|lo\\d+|docker\\d*|veth.*|br-.*|virbr\\d*|vmnet\\d*|vboxnet\\d*|"
                    + "tun\\d*|tap\\d*|utun\\d*|awdl\\d*|llw\\d*|anpi\\d*|bridge\\d*|"
                    + "gif\\d*|stf\\d*|tailscale\\d*|zt\\w*)$",
            Pattern.CASE_INSENSITIVE);

    private NetworkAddressResolver() {
    }

    /** 纯函数：虚拟/隧道类网卡名（这些网卡上的地址通常不是对外服务地址）。 */
    static boolean isVirtualInterface(String name) {
        return name != null && VIRTUAL_IF.matcher(name).matches();
    }

    /** 纯函数：从候选地址里挑最像局域网地址的一个；无可用地址返回 empty。 */
    static Optional<String> chooseIpv4(Collection<String> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(Objects::nonNull)
                .filter(NetworkAddressResolver::isUsableIpv4)
                .sorted(Comparator.comparingInt(NetworkAddressResolver::preference).reversed()
                        .thenComparing(Comparator.naturalOrder()))
                .findFirst();
    }

    private static boolean isUsableIpv4(String address) {
        return !address.isBlank()
                && !address.startsWith("127.")
                && !address.startsWith("169.254.")
                && !"0.0.0.0".equals(address);
    }

    private static int preference(String address) {
        if (address.startsWith("192.168.")) return 3;
        if (address.startsWith("10.")) return 2;
        if (address.startsWith("172.")) {
            try {
                int second = Integer.parseInt(address.split("\\.")[1]);
                if (second >= 16 && second <= 31) return 1;
            } catch (RuntimeException ignored) {
                // 落到普通地址
            }
        }
        return 0;
    }

    /** 探测本机对外 IPv4；没有可用网卡时返回 null。 */
    public static String detectIpv4() {
        List<String> candidates = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()
                        || isVirtualInterface(ni.getName())) {
                    continue;
                }
                Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address
                            && !address.isLoopbackAddress()
                            && !address.isLinkLocalAddress()
                            && !address.isAnyLocalAddress()) {
                        candidates.add(address.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
            // 某些平台枚举网卡会抛 SecurityException/IOException，交给调用方回退
        }
        return chooseIpv4(candidates).orElse(null);
    }

    /** 容器环境：容器内网 IP 不能作为 Webhook 对外地址。 */
    public static boolean inContainer() {
        return Files.exists(Path.of("/.dockerenv"))
                || System.getenv("KUBERNETES_SERVICE_HOST") != null;
    }
}
