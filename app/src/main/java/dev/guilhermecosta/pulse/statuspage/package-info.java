/**
 * Status page: the public view of service health (HTML at {@code /}, JSON at {@code /api/status}).
 *
 * <p>A pure read model: it combines the query APIs of {@code probing}
 * ({@link dev.guilhermecosta.pulse.probing.ProbingStatistics}) and {@code incidents}
 * ({@link dev.guilhermecosta.pulse.incidents.IncidentHistory}) and owns no tables.
 * Only monitor names are shown publicly, never their URLs.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Status page")
package dev.guilhermecosta.pulse.statuspage;
