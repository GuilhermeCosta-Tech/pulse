package dev.guilhermecosta.pulse.probing.internal;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

import org.springframework.stereotype.Component;

/**
 * SSRF protection: decides whether Pulse may send a request to a host.
 *
 * <p>Pulse fetches user-supplied URLs, so without this check anyone able to create a monitor could
 * make the server call internal services or the cloud metadata endpoint (169.254.169.254) and read
 * the results through check details. Every address the host resolves to must be public.
 *
 * <p>Known limitation: the HTTP client resolves the host again when connecting, so a DNS record
 * that changes between the check and the connection (DNS rebinding) is not covered. Closing that
 * gap requires pinning the resolved address in the client and is tracked for a later milestone.
 */
@Component
class TargetAddressPolicy {

	private final boolean allowPrivateTargets;

	TargetAddressPolicy(ProbingProperties properties) {
		this.allowPrivateTargets = properties.allowPrivateTargets();
	}

	/**
	 * @return {@code null} if the host is allowed, otherwise a reason it was blocked
	 * @throws UnknownHostException if the host cannot be resolved
	 */
	String check(String host) throws UnknownHostException {
		if (allowPrivateTargets) {
			return null;
		}
		for (InetAddress address : InetAddress.getAllByName(host)) {
			if (isNonPublic(address)) {
				return "target resolves to a non-public address";
			}
		}
		return null;
	}

	static boolean isNonPublic(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
				|| address.isSiteLocalAddress() || address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (address instanceof Inet4Address) {
			int first = b[0] & 0xFF;
			int second = b[1] & 0xFF;
			return first == 0 // "this network"
					|| (first == 100 && second >= 64 && second <= 127) // carrier-grade NAT 100.64.0.0/10
					|| (first == 198 && (second == 18 || second == 19)) // benchmarking 198.18.0.0/15
					|| first >= 240; // reserved + broadcast
		}
		if (address instanceof Inet6Address) {
			return (b[0] & 0xFE) == 0xFC // unique local fc00::/7
					|| isIpv4Mapped(b) && isNonPublic(toIpv4(b));
		}
		return true;
	}

	private static boolean isIpv4Mapped(byte[] b) {
		for (int i = 0; i < 10; i++) {
			if (b[i] != 0) {
				return false;
			}
		}
		return (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF;
	}

	private static InetAddress toIpv4(byte[] b) {
		try {
			return InetAddress.getByAddress(new byte[] { b[12], b[13], b[14], b[15] });
		}
		catch (UnknownHostException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
