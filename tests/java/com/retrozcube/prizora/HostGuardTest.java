package com.retrozcube.prizora;

/**
 * The sealed preview's private-host guard (M9): IPv6 literals in
 * every spelling that names a private address, and public hosts
 * left alone. Driven on the JVM by tests/prizora.test.js.
 */
public class HostGuardTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static void blocked(String host) {
        ok(HostGuard.isPrivateHost(host), "blocked: " + host);
    }

    private static void allowed(String host) {
        ok(!HostGuard.isPrivateHost(host), "allowed: " + host);
    }

    public static void main(String[] args) {
        // Familiar spellings.
        blocked("::1");
        blocked("::");
        blocked("fe80::1");
        blocked("fd00::1");
        blocked("fc12:3456::1");
        blocked("ff02::1");
        blocked("127.0.0.1");
        blocked("10.0.0.5");
        blocked("192.168.1.1");
        blocked("100.64.0.1");
        blocked("localhost");
        blocked("printer.local");
        blocked("box.example.ts.net");
        blocked("nas");

        // M9: the same addresses in other spellings.
        blocked("0:0:0:0:0:0:0:1");
        blocked("0000:0000:0000:0000:0000:0000:0000:0001");
        blocked("0:0:0:0:0:0:0:0");
        blocked("::ffff:127.0.0.1");
        blocked("::ffff:7f00:1");
        blocked("0:0:0:0:0:ffff:7f00:0001");
        blocked("::127.0.0.1");
        blocked("::a00:1");
        blocked("64:ff9b::127.0.0.1");
        blocked("64:ff9b::7f00:1");
        blocked("64:ff9b:1::a00:1");
        blocked("2002:7f00:1::1");
        blocked("2002:c0a8:101::1");
        blocked("fe80::1%25eth0");
        blocked("fe80::1%eth0");
        blocked("febf::1");
        blocked("fec0::1");
        blocked("2001:db8::1");
        blocked("100::1");
        blocked("[::1]");
        blocked("not:an:address");
        blocked("12345::1");
        blocked("::ffff:999.0.0.1");

        // Batch 6: non-canonical IPv4 spellings.
        blocked("127.1");
        blocked("0177.0.0.1");
        blocked("0x7f.0.0.1");
        blocked("0x7f000001");
        blocked("2130706433");
        blocked("192.168.257");
        blocked("1.2.3.4.5");
        blocked("%31%32%37.0.0.1");
        blocked("010.0.0.1");

        // Public hosts and addresses stay reachable for CDNs.
        allowed("cdn.example.com");
        allowed("123.example.com");
        allowed("9.9.9.9");
        allowed("8.8.8.8");
        allowed("1.1.1.1");
        allowed("2606:4700:4700::1111");
        allowed("2001:4860:4860::8888");
        allowed("::ffff:8.8.8.8");
        allowed("64:ff9b::8.8.8.8");
        allowed("2002:808:808::1");

        System.out.println("HostGuard: " + checks + " checks");
    }
}
