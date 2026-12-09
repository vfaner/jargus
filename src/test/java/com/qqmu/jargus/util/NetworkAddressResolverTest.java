package com.qqmu.jargus.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkAddressResolverTest {

    @Test
    void prefersLanAddressOverVpnAndOther() {
        Optional<String> chosen = NetworkAddressResolver.chooseIpv4(
                List.of("172.16.5.4", "10.8.0.2", "192.168.1.23", "203.0.113.9"));
        assertEquals(Optional.of("192.168.1.23"), chosen);
    }

    @Test
    void prefersPrivateOverPublic() {
        assertEquals(Optional.of("10.0.0.7"),
                NetworkAddressResolver.chooseIpv4(List.of("203.0.113.9", "10.0.0.7")));
    }

    @Test
    void skipsLoopbackAndLinkLocal() {
        assertEquals(Optional.of("192.168.1.9"),
                NetworkAddressResolver.chooseIpv4(
                        List.of("127.0.0.1", "169.254.3.4", "0.0.0.0", "192.168.1.9")));
        assertTrue(NetworkAddressResolver.chooseIpv4(List.of("127.0.0.1", "169.254.3.4")).isEmpty());
    }

    @Test
    void recognizesVirtualInterfaces() {
        assertTrue(NetworkAddressResolver.isVirtualInterface("docker0"));
        assertTrue(NetworkAddressResolver.isVirtualInterface("veth12ab"));
        assertTrue(NetworkAddressResolver.isVirtualInterface("utun3"));
        assertTrue(NetworkAddressResolver.isVirtualInterface("br-9f3c"));
        assertFalse(NetworkAddressResolver.isVirtualInterface("en0"));
        assertFalse(NetworkAddressResolver.isVirtualInterface("eth0"));
        assertFalse(NetworkAddressResolver.isVirtualInterface(null));
    }
}
