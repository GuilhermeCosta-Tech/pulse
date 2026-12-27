package dev.guilhermecosta.pulse;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Gives tests a clean slate in the shared database. */
public final class TestDatabase {

	private static final int ATTEMPTS = 10;

	private TestDatabase() {
	}

	/**
	 * Empties every application table. TRUNCATE locks the tables one after the other, so it can
	 * deadlock with a probe or listener of the running application; PostgreSQL then aborts one of the
	 * two, and simply trying again is enough.
	 */
	public static void clear(JdbcClient jdbc) {
		for (int attempt = 1;; attempt++) {
			try {
				jdbc.sql("TRUNCATE monitor, probe_target, check_result, check_rollup_hourly, incident, "
						+ "incident_monitor_state, notification_delivery, event_publication").update();
				return;
			}
			catch (PessimisticLockingFailureException ex) {
				if (attempt == ATTEMPTS) {
					throw ex;
				}
			}
		}
	}

}
