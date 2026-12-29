package org.opentmf.query.tmf630.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.function.Consumer;
import org.opentmf.query.tmf630.listquery.Tmf630ListQueryListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.function.SingletonSupplier;

/**
 * Records the total-count queries as the timer {@code opentmf.tmf630.total.count.query}, tagged
 * {@code entity} and {@code outcome} ({@code success} / {@code error}), and the JSONB lists sorted
 * on an undeclared path as the counter {@code opentmf.tmf630.jsonb.undeclared.sorts}, tagged
 * {@code entity}. A meter is registered on its first event. With several registries and no primary
 * one there is no telling which to use, so nothing is recorded.
 */
final class Tmf630ListQueryMetrics implements Tmf630ListQueryListener {

  static final String TOTAL_COUNT_QUERY = "opentmf.tmf630.total.count.query";
  static final String UNDECLARED_SORTS = "opentmf.tmf630.jsonb.undeclared.sorts";

  private static final String ENTITY = "entity";

  /** Looked up on the first list, not at startup: the registry may itself need the executors. */
  private final SingletonSupplier<MeterRegistry> registry;

  Tmf630ListQueryMetrics(ObjectProvider<MeterRegistry> registry) {
    this.registry = SingletonSupplier.ofNullable(registry::getIfUnique);
  }

  @Override
  public void totalCounted(String entity, Duration duration, boolean failed) {
    withRegistry(
        meters ->
            Timer.builder(TOTAL_COUNT_QUERY)
                .description("The query for a list's total count")
                .tag(ENTITY, entity)
                .tag("outcome", failed ? "error" : "success")
                .register(meters)
                .record(duration));
  }

  @Override
  public void sortedOnUndeclaredPath(String entity) {
    withRegistry(
        meters ->
            Counter.builder(UNDECLARED_SORTS)
                .description("JSONB lists sorted on a path no declared column serves")
                .tag(ENTITY, entity)
                .register(meters)
                .increment());
  }

  private void withRegistry(Consumer<MeterRegistry> event) {
    MeterRegistry meters = registry.get();
    if (meters != null) {
      event.accept(meters);
    }
  }
}
