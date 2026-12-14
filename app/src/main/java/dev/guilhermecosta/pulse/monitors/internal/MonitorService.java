package dev.guilhermecosta.pulse.monitors.internal;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases for managing monitors.
 *
 * <p>Every state change publishes an event inside the same transaction. With the JDBC event
 * publication registry the event is persisted atomically with the change (transactional outbox),
 * so listeners in other modules eventually see every change even if the process crashes.
 */
@Service
@Transactional
class MonitorService {

	private final MonitorRepository repository;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	MonitorService(MonitorRepository repository, ApplicationEventPublisher events, Clock clock) {
		this.repository = repository;
		this.events = events;
		this.clock = clock;
	}

	Monitor create(MonitorSpec spec) {
		var saved = repository.save(Monitor.create(spec, clock.instant()));
		events.publishEvent(saved.toUpsertedEvent());
		return saved;
	}

	/**
	 * Replaces a monitor's attributes.
	 *
	 * @throws org.springframework.dao.OptimisticLockingFailureException if {@code expectedVersion}
	 *                                                                   is not the current version
	 */
	Monitor update(UUID id, MonitorSpec spec, long expectedVersion) {
		var current = get(id);
		var saved = repository.save(current.update(spec, expectedVersion, clock.instant()));
		events.publishEvent(saved.toUpsertedEvent());
		return saved;
	}

	void delete(UUID id) {
		var current = get(id);
		repository.delete(current);
		events.publishEvent(current.toDeletedEvent());
	}

	@Transactional(readOnly = true)
	Monitor get(UUID id) {
		return repository.findById(id).orElseThrow(() -> new MonitorNotFoundException(id));
	}

	@Transactional(readOnly = true)
	List<Monitor> list() {
		return repository.findAllByOrderByNameAsc();
	}

}
