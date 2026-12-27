package dev.guilhermecosta.pulse.statuspage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import dev.guilhermecosta.pulse.MutableClock;
import dev.guilhermecosta.pulse.incidents.IncidentHistory;
import dev.guilhermecosta.pulse.probing.ProbingStatistics;
import dev.guilhermecosta.pulse.statuspage.internal.RenderedStatus.Body;

class StatusServiceTest {

	private final ProbingStatistics probing = mock();
	private final StatusRenderer renderer = mock();
	private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
	private final StatusService service = new StatusService(probing, mock(IncidentHistory.class), renderer,
			new StatusPageProperties("Status", 0.999, 30, Duration.ofSeconds(15)), clock);

	@BeforeEach
	void rendersANewObjectEachTime() {
		when(renderer.render(any())).thenAnswer(call -> {
			var body = Body.of(new byte[0]);
			return new RenderedStatus(body, body, body);
		});
	}

	@Test
	void computesAndRendersOncePerTtl() {
		var first = service.current();
		clock.advance(Duration.ofSeconds(14));
		assertThat(service.current()).isSameAs(first);

		clock.advance(Duration.ofSeconds(1));
		assertThat(service.current()).isNotSameAs(first);
		verify(renderer, times(2)).render(any());
	}

	@Test
	void servesTheLastSnapshotWhileTheDatabaseIsDownAndRecovers() {
		var beforeOutage = service.current();
		when(probing.activeTargets()).thenThrow(new DataAccessResourceFailureException("down"));
		clock.advance(Duration.ofMinutes(1));

		assertThat(service.current()).isSameAs(beforeOutage);
		assertThat(service.current()).isSameAs(beforeOutage);
		verify(probing, times(2)).activeTargets(); // the second visitor did not wait for the database

		reset(probing);
		clock.advance(StatusService.RETRY_AFTER_FAILURE);
		assertThat(service.current()).isNotSameAs(beforeOutage);
	}

	@Test
	void failsWhenThereIsNothingToServeYet() {
		when(probing.activeTargets()).thenThrow(new DataAccessResourceFailureException("down"));

		assertThatThrownBy(service::current).isInstanceOf(DataAccessResourceFailureException.class);
	}

	@Test
	void visitorsDoNotWaitForARefreshInProgress() throws Exception {
		var previous = service.current();
		clock.advance(Duration.ofMinutes(1));
		var refreshing = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		when(probing.activeTargets()).thenAnswer(call -> {
			refreshing.countDown();
			release.await(10, TimeUnit.SECONDS);
			return java.util.List.of();
		});
		var refresher = CompletableFuture.supplyAsync(service::current);
		assertThat(refreshing.await(10, TimeUnit.SECONDS)).isTrue();

		assertThat(service.current()).isSameAs(previous);

		release.countDown();
		assertThat(refresher.get(10, TimeUnit.SECONDS)).isNotSameAs(previous);
	}

}
