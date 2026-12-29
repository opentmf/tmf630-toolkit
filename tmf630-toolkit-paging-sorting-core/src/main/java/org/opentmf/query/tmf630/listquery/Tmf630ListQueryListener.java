package org.opentmf.query.tmf630.listquery;

import java.time.Duration;

/**
 * Told about the queries behind a list the toolkit runs itself: the correlated-sort executors (JPA
 * and MongoDB), the JSONB filter executor and the split-collection child lists. A list read
 * through a Spring Data repository ({@code repository.findAll(predicate, pageable)}) is not
 * reported: Spring Data runs its count, not the toolkit.
 *
 * <p>The auto-configuration contributes the Micrometer meters when a {@code MeterRegistry} is
 * present; an application may add its own beans. A listener runs on the request's thread, on every
 * list, so it must be fast. An exception it throws is logged and never fails the list.
 *
 * <p>{@code entity} always comes from the application's code, never from a request, so it is safe
 * as a metric tag: the JPA entity name ({@code @Entity(name)}, else the class name; for JSONB the
 * row entity's), the document class's simple name on MongoDB, and {@code <parent>.<field>} for a
 * split collection's child list.
 *
 * @since 3.7.0
 */
public interface Tmf630ListQueryListener {

  /**
   * The query for a list's total count ended.
   *
   * @param entity the listed entity
   * @param duration how long the count query took
   * @param failed whether it threw; the exception goes on to the caller unchanged
   */
  default void totalCounted(String entity, Duration duration, boolean failed) {}

  /**
   * A JSONB list is about to run with at least one sort term that no declared column serves; told
   * once per list, however many such terms it has.
   *
   * @param entity the listed row entity
   */
  default void sortedOnUndeclaredPath(String entity) {}
}
