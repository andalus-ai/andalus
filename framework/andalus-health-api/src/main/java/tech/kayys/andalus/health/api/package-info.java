/**
 * Dependency-free health contracts shared by framework integrations and hosts.
 *
 * <p>This package deliberately contains no CDI, Quarkus, MicroProfile,
 * Mutiny, metrics, tracing, persistence or transport types. Runtime adapters
 * are responsible for discovering probes, applying host policy and exposing
 * health through platform-specific endpoints.</p>
 */
package tech.kayys.andalus.health.api;
