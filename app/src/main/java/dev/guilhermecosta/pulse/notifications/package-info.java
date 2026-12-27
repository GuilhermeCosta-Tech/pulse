/**
 * Notifications: tells humans about incidents (Telegram and Discord, or the log when no channel is configured).
 *
 * <p>Delivery is idempotent per incident transition and channel, retried with exponential backoff,
 * and safe to run on several replicas at once. Consumes
 * {@link dev.guilhermecosta.pulse.incidents.IncidentOpened} and
 * {@link dev.guilhermecosta.pulse.incidents.IncidentResolved}; publishes nothing.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Notifications")
package dev.guilhermecosta.pulse.notifications;
