package dev.guilhermecosta.pulse.probing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TargetAddressPolicyTest {

	@ParameterizedTest
	@ValueSource(strings = { "127.0.0.1", // loopback
			"10.1.2.3", "172.16.0.1", "192.168.1.1", // RFC 1918
			"169.254.169.254", // link-local: cloud metadata endpoint
			"100.64.0.1", // carrier-grade NAT
			"0.0.0.0", "255.255.255.255", "224.0.0.1", // unspecified, broadcast, multicast
			"::1", "fe80::1", "fd00::1", // IPv6 loopback, link-local, unique local
			"::ffff:127.0.0.1", "::ffff:169.254.169.254" // IPv4-mapped IPv6
	})
	void blocksNonPublicAddresses(String ip) throws UnknownHostException {
		assertThat(TargetAddressPolicy.isNonPublic(InetAddress.getByName(ip))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "1.1.1.1", "8.8.8.8", "140.82.112.3", "2606:4700:4700::1111" })
	void allowsPublicAddresses(String ip) throws UnknownHostException {
		assertThat(TargetAddressPolicy.isNonPublic(InetAddress.getByName(ip))).isFalse();
	}

	@Test
	void checkReportsBlockedHostAndCanBeRelaxedForLocalDevelopment() throws UnknownHostException {
		var strict = new TargetAddressPolicy(properties(false));
		var relaxed = new TargetAddressPolicy(properties(true));

		assertThat(strict.check("localhost")).isNotNull();
		assertThat(strict.check("1.1.1.1")).isNull();
		assertThat(relaxed.check("localhost")).isNull();
	}

	private static ProbingProperties properties(boolean allowPrivateTargets) {
		return new ProbingProperties(true, Duration.ofSeconds(1), 100, 10, allowPrivateTargets, "test");
	}

}
