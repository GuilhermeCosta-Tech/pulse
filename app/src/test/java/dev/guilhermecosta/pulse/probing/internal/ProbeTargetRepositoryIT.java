package dev.guilhermecosta.pulse.probing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.guilhermecosta.pulse.TestDatabase;
import dev.guilhermecosta.pulse.TestcontainersConfiguration;
import dev.guilhermecosta.pulse.monitors.MonitorDeleted;
import dev.guilhermecosta.pulse.monitors.MonitorUpserted;
import dev.guilhermecosta.pulse.monitors.ProbeMethod;

@SpringBootTest(properties = "pulse.probing.enabled=false")
@Import(TestcontainersConfiguration.class)
class ProbeTargetRepositoryIT {

	private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

	@Autowired
	ProbeTargetRepository targets;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void cleanUp() {
		TestDatabase.clear(jdbc);
	}

	@Test
	void ignoresStaleAndDuplicateEvents() {
		var id = UUID.randomUUID();

		assertThat(targets.upsert(upserted(id, "https://v1.example", 0), NOW)).isTrue();
		assertThat(targets.upsert(upserted(id, "https://v2.example", 1), NOW)).isTrue();
		assertThat(targets.upsert(upserted(id, "https://v1.example", 0), NOW)).as("reordered").isFalse();
		assertThat(targets.upsert(upserted(id, "https://v2.example", 1), NOW)).as("redelivered").isFalse();

		assertThat(urlOf(id)).isEqualTo("https://v2.example");
	}

	@Test
	void deletedTargetIsNeverResurrectedByALateUpsert() {
		var id = UUID.randomUUID();
		targets.upsert(upserted(id, "https://example.com", 0), NOW);

		assertThat(targets.markDeleted(new MonitorDeleted(id, 1), NOW)).isTrue();
		assertThat(targets.upsert(upserted(id, "https://example.com", 0), NOW)).isFalse();

		assertThat(targets.claimDue(NOW, 10)).isEmpty();
	}

	@Test
	void deleteArrivingBeforeCreateLeavesATombstone() {
		var id = UUID.randomUUID();

		targets.markDeleted(new MonitorDeleted(id, 1), NOW);
		targets.upsert(upserted(id, "https://example.com", 0), NOW);

		assertThat(targets.claimDue(NOW, 10)).isEmpty();
	}

	@Test
	void claimReschedulesTargetsByTheirInterval() {
		var id = UUID.randomUUID();
		targets.upsert(upserted(id, "https://example.com", 0), NOW);

		assertThat(targets.claimDue(NOW, 10)).extracting(ProbeTarget::monitorId).containsExactly(id);
		assertThat(targets.claimDue(NOW.plusSeconds(59), 10)).as("before the interval elapses").isEmpty();
		assertThat(targets.claimDue(NOW.plusSeconds(60), 10)).extracting(ProbeTarget::monitorId).containsExactly(id);
	}

	@Test
	void concurrentClaimersNeverReceiveTheSameTarget() throws Exception {
		int targetCount = 500;
		for (int i = 0; i < targetCount; i++) {
			targets.upsert(upserted(UUID.randomUUID(), "https://example.com/" + i, 0), NOW);
		}

		int claimers = 8;
		var start = new CountDownLatch(1);
		var tasks = new ArrayList<Callable<List<UUID>>>();
		for (int c = 0; c < claimers; c++) {
			tasks.add(() -> {
				start.await();
				var claimed = new ArrayList<UUID>();
				List<ProbeTarget> batch;
				while (!(batch = targets.claimDue(NOW, 25)).isEmpty()) {
					batch.forEach(t -> claimed.add(t.monitorId()));
				}
				return claimed;
			});
		}

		var all = new ArrayList<UUID>();
		try (var executor = Executors.newFixedThreadPool(claimers)) {
			var futures = tasks.stream().map(executor::submit).toList();
			start.countDown();
			for (var future : futures) {
				all.addAll(future.get());
			}
		}

		assertThat(all).hasSize(targetCount);
		assertThat(new HashSet<>(all)).as("no target claimed twice").hasSize(targetCount);
	}

	private String urlOf(UUID id) {
		return jdbc.sql("SELECT url FROM probe_target WHERE monitor_id = ?").param(id).query(String.class).single();
	}

	private static MonitorUpserted upserted(UUID id, String url, long version) {
		return new MonitorUpserted(id, "test", url, ProbeMethod.GET, 200, 60, 1_000, true, version);
	}

}
