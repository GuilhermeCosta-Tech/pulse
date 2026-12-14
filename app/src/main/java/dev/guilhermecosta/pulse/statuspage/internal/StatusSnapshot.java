package dev.guilhermecosta.pulse.statuspage.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Everything the status page shows, computed once and cached. Serialized as-is by
 * {@code GET /api/status}; the {@code ...Text()} helpers are for the HTML view only.
 */
record StatusSnapshot(
		Instant generatedAt,
		String title,
		double sloTarget,
		int historyDays,
		OverallStatus overall,
		List<Component> components,
		List<IncidentEntry> incidents) {

	static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'")
		.withZone(ZoneOffset.UTC);

	static final DateTimeFormatter SECOND = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
		.withZone(ZoneOffset.UTC);

	public String generatedAtText() {
		return SECOND.format(generatedAt);
	}

	public String sloText() {
		return String.format(Locale.ROOT, "%.2f%% over %d days", sloTarget * 100, historyDays);
	}

	enum ComponentStatus {
		OPERATIONAL("Operational"), DEGRADED("Degraded"), OUTAGE("Outage"), UNKNOWN("Pending first check");

		private final String label;

		ComponentStatus(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		public String cssClass() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	enum OverallStatus {
		ALL_OPERATIONAL("All systems operational"), DEGRADED("Degraded performance"),
		PARTIAL_OUTAGE("Partial outage"), MAJOR_OUTAGE("Major outage"), UNKNOWN("Checking systems…"),
		NO_COMPONENTS("No monitors configured yet");

		private final String label;

		OverallStatus(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		public String cssClass() {
			return switch (this) {
				case ALL_OPERATIONAL -> "operational";
				case DEGRADED -> "degraded";
				case PARTIAL_OUTAGE, MAJOR_OUTAGE -> "outage";
				case UNKNOWN, NO_COMPONENTS -> "unknown";
			};
		}

	}

	/**
	 * @param uptime24h            fraction in [0, 1], or {@code null} without data
	 * @param uptimeHistory        over {@code historyDays}
	 * @param errorBudgetRemaining 1 = untouched, 0 = exhausted, negative = overspent; {@code null} without data
	 */
	record Component(
			UUID id,
			String name,
			ComponentStatus status,
			Double uptime24h,
			Double uptimeHistory,
			Integer p95LatencyMs24h,
			Double errorBudgetRemaining,
			List<Day> days) {

		public String uptimeHistoryText() {
			return percent(uptimeHistory);
		}

		public String uptime24hText() {
			return percent(uptime24h);
		}

		public String errorBudgetText() {
			if (errorBudgetRemaining == null) {
				return "–";
			}
			return errorBudgetRemaining <= 0 ? "exhausted"
					: String.format(Locale.ROOT, "%.0f%% left", errorBudgetRemaining * 100);
		}

		public String p95Text() {
			return p95LatencyMs24h == null ? "–" : p95LatencyMs24h + " ms";
		}

	}

	/** One bar of the daily history. */
	record Day(LocalDate date, Double uptime, Level level) {

		enum Level {
			NO_DATA, GOOD, MINOR, MAJOR;

			public String cssClass() {
				return name().toLowerCase(Locale.ROOT).replace('_', '-');
			}

		}

		public String tooltip() {
			return date + ": " + (uptime == null ? "no data" : percent(uptime) + " uptime");
		}

	}

	record IncidentEntry(UUID id, String componentName, String reason, Instant startedAt, Instant resolvedAt,
			Duration duration) {

		public boolean open() {
			return resolvedAt == null;
		}

		public String durationText() {
			return humanDuration(duration);
		}

		public String startedAtText() {
			return MINUTE.format(startedAt);
		}

	}

	static String percent(Double ratio) {
		if (ratio == null) {
			return "–";
		}
		// Truncate rather than round so 99.9995% is never shown as a misleading "100.00%".
		double truncated = Math.floor(ratio * 10_000) / 100;
		return String.format(Locale.ROOT, "%.2f%%", truncated);
	}

	static String humanDuration(Duration d) {
		if (d.toDays() > 0) {
			return d.toDays() + "d " + d.toHoursPart() + "h";
		}
		if (d.toHours() > 0) {
			return d.toHours() + "h " + d.toMinutesPart() + "m";
		}
		if (d.toMinutes() > 0) {
			return d.toMinutes() + "m";
		}
		return Math.max(0, d.toSeconds()) + "s";
	}

}
