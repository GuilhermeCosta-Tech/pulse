package dev.guilhermecosta.pulse.monitors.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.ListCrudRepository;

interface MonitorRepository extends ListCrudRepository<Monitor, UUID> {

	List<Monitor> findAllByOrderByNameAsc();

}
