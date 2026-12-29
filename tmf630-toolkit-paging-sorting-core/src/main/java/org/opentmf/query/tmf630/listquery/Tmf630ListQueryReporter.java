package org.opentmf.query.tmf630.listquery;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Times a list's total-count query and tells the {@link Tmf630ListQueryListener}s. What a listener
 * throws is logged here: it never fails the list, never hides the count's own exception and never
 * keeps the next listener from hearing.
 *
 * @since 3.7.0
 */
public final class Tmf630ListQueryReporter {

  private static final Logger log = LoggerFactory.getLogger(Tmf630ListQueryReporter.class);

  /** Reports to nobody. */
  public static final Tmf630ListQueryReporter NONE = new Tmf630ListQueryReporter(List.of());

  private final List<Tmf630ListQueryListener> listeners;

  /**
   * @param listeners told in this order
   */
  public Tmf630ListQueryReporter(List<Tmf630ListQueryListener> listeners) {
    this.listeners = List.copyOf(listeners);
  }

  /**
   * Runs {@code count}, reports how long it took and returns its total. An exception is reported
   * as a failed count and goes on unchanged.
   *
   * @param entity the listed entity, as {@link Tmf630ListQueryListener} describes it
   * @param count runs the total-count query
   */
  public long timeTotalCount(String entity, LongSupplier count) {
    if (listeners.isEmpty()) {
      return count.getAsLong();
    }
    long start = System.nanoTime();
    boolean failed = true;
    try {
      long total = count.getAsLong();
      failed = false;
      return total;
    } finally {
      totalCounted(entity, start, failed);
    }
  }

  /** Reports a JSONB list with a sort term no declared column serves. */
  public void sortedOnUndeclaredPath(String entity) {
    tell(listener -> listener.sortedOnUndeclaredPath(entity));
  }

  private void totalCounted(String entity, long start, boolean failed) {
    Duration duration = Duration.ofNanos(System.nanoTime() - start);
    tell(listener -> listener.totalCounted(entity, duration, failed));
  }

  private void tell(Consumer<Tmf630ListQueryListener> event) {
    for (Tmf630ListQueryListener listener : listeners) {
      try {
        event.accept(listener);
      } catch (RuntimeException e) {
        log.warn("{} failed; the list is not affected", listener.getClass().getName(), e);
      }
    }
  }
}
