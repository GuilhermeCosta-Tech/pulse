# A guided tour of the code

Pulse is one Spring Boot application that does one loop: **probe URLs → notice failures → open an incident → tell someone → show it on a page.**

## Follow one failure through the code

All paths are under `app/src/main/java/dev/guilhermecosta/pulse/`. Read them in this order:

1. **`monitors/internal/MonitorController`** (JSON) or **`AdminController`** (web page) receives a new monitor. **`MonitorService`** saves it and publishes `MonitorUpserted` in the same transaction.
2. **`probing/internal/MonitorEventsListener`** hears that event and copies the monitor into the table `probe_target`. From here on, probing never looks at the `monitor` table.
3. **`ProbeScheduler`** runs every second. `ProbeTargetRepository.claimDue` picks the targets that are due; `SKIP LOCKED` stops two replicas from picking the same one.
4. **`HttpProber`** makes the request on a virtual thread, after **`TargetAddressPolicy`** has refused private addresses.
5. **`ProbeRecorder`** saves the result, counts consecutive failures and publishes `ProbeFailed` or `ProbeRecovered`.
6. **`incidents/internal/IncidentService`** opens an incident at the third failure in a row and publishes `IncidentOpened`.
7. **`notifications/internal/IncidentAlertListener`** → **`DeliveryService`** → `TelegramNotifier`, `DiscordNotifier` or `LoggingNotifier`. Failed sends are retried later.
8. **`statuspage/internal/StatusService`** collects everything, **`StatusAssembler`** computes the numbers, **`StatusRenderer`** turns them into HTML and JSON every 15 seconds.

## Three ideas that explain the rest

- **Modules talk through events and small interfaces.** Classes directly in `probing/` are public; `probing/internal/` is private. `ModularityTests` fails the build if a module breaks this.
- **Events are rows in the database** (`event_publication`), written in the same transaction as the change. If the app crashes, they are still there and are delivered again. So every listener must cope with seeing an event twice, usually by comparing a version or a time.
- **Two copies of the app may run at once.** Whenever you see `SKIP LOCKED`, `ON CONFLICT` or a lease, it is there for that.

## Where to look

| To change... | Look at |
|---|---|
| Settings and defaults | `app/src/main/resources/application.yaml` (each can be set as an environment variable: `pulse.admin.password` → `PULSE_ADMIN_PASSWORD`) |
| Tables | `app/src/main/resources/db/migration/` (add a new `V9__...sql`; never edit old ones) |
| Pages | `app/src/main/resources/templates/`, `static/` |
| Who can access what | `SecurityConfiguration` |
| A new chat channel | Implement `Notifier`, register it in `NotificationsConfiguration` |
| Why something is the way it is | `docs/adr/` |

The tests read like a specification. Start with `IncidentFlowIT`: it runs the whole loop above.
