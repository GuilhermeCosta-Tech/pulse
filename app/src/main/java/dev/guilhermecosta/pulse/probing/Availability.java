package dev.guilhermecosta.pulse.probing;

/**
 * Probe counts over a period. Availability is sample-based (successful probes / probes), which
 * matches time-based availability because each monitor is probed at a fixed interval.
 */
public record Availability(long checks, long upChecks) {

	public static final Availability NONE = new Availability(0, 0);

	public long downChecks() {
		return checks - upChecks;
	}

	/** Fraction of successful probes in [0, 1], or {@code null} without data. */
	public Double ratio() {
		return checks == 0 ? null : (double) upChecks / checks;
	}

	public Availability plus(Availability other) {
		return new Availability(checks + other.checks, upChecks + other.upChecks);
	}

}
