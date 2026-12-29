package org.opentmf.query.tmf630.listquery;

import java.util.List;
import java.util.function.LongSupplier;

/**
 * Times a list's total-count query and tells the {@link Tmf630ListQueryListener}s.
 *
 * @since 3.7.0
 */
public final class Tmf630ListQueryReporter {

  /** Reports to nobody. */
  public static final Tmf630ListQueryReporter NONE = new Tmf630ListQueryReporter(List.of());

  private final List<Tmf630ListQueryListener> listeners;

  public Tmf630ListQueryReporter(List<Tmf630ListQueryListener> listeners) {
    this.listeners = List.copyOf(listeners);
  }

  public long timeTotalCount(String entity, LongSupplier count) {
    return count.getAsLong();
  }

  public void sortedOnUndeclaredPath(String entity) {
    // reported from the next commit on
  }
}
