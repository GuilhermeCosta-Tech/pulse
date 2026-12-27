# Pulse's own objectives

A monitoring system must be more reliable than what it monitors, so Pulse measures itself.

| Objective (30 days) | Indicator | Alert |
|---|---|---|
| 99.9 % of probes start within 5 s of their schedule | `pulse_probe_schedule_lag_seconds` | `PulseProbesLate` |
| No incident notification is given up | `pulse_notifications_total{result="abandoned"}` | `PulseAlertLost` |
| 99 % of status page requests take under 250 ms | `http_server_requests_seconds` | `PulsePageErrors` (errors only) |

Also alerted: `PulseDown` (no instance answers) and `PulseOutboxStuck` (an event unprocessed for 10 minutes).

- Dashboard: import [`grafana-dashboard.json`](../deploy/monitoring/grafana-dashboard.json).
- Rules: [`alerts.yaml`](../deploy/monitoring/alerts.yaml), tested by `alerts_test.yaml` in CI.
- Pulse cannot report its own death. Send these alerts from Grafana Cloud, not through Pulse.
- `pulse_outbox_*` and `pulse_incidents_open` come from the shared database: use `max`, not `sum`, across replicas.
