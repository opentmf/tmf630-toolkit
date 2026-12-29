package org.opentmf.query.tmf630.listquery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class Tmf630ListQueryReporterTest {

  private final Heard first = new Heard();
  private final Heard second = new Heard();

  @Test
  @DisplayName("the total is returned, and every listener is told the entity and the time")
  void aCountIsTimed() {
    Tmf630ListQueryReporter reporter = new Tmf630ListQueryReporter(List.of(first, second));

    long total = reporter.timeTotalCount("Order", sleeping(20, 7L));

    assertEquals(7L, total);
    assertEquals(List.of("Order failed=false"), first.events);
    assertEquals(first.events, second.events);
    assertTrue(first.duration.toMillis() >= 20, () -> "too short: " + first.duration);
  }

  @Test
  @DisplayName("a failed count is reported as failed, and its own exception goes on")
  void aFailedCountIsTimedAndRethrown() {
    IllegalStateException timeout = new IllegalStateException("statement timeout");
    Tmf630ListQueryReporter reporter = new Tmf630ListQueryReporter(List.of(first));
    LongSupplier count = failing(timeout);

    RuntimeException thrown =
        assertThrows(RuntimeException.class, () -> reporter.timeTotalCount("Order", count));

    assertSame(timeout, thrown);
    assertEquals(List.of("Order failed=true"), first.events);
  }

  @Test
  @DisplayName("a listener's exception never fails the list, nor keeps the next listener waiting")
  void aThrowingListenerDoesNotFailTheList() {
    Tmf630ListQueryReporter reporter =
        new Tmf630ListQueryReporter(List.of(new Throwing(), first));

    assertEquals(3L, reporter.timeTotalCount("Order", () -> 3L));
    reporter.sortedOnUndeclaredPath("Order");

    assertEquals(List.of("Order failed=false", "Order undeclared sort"), first.events);
  }

  @Test
  @DisplayName("a listener's exception never hides the count's own")
  void aThrowingListenerDoesNotHideTheCountsException() {
    IllegalStateException timeout = new IllegalStateException("statement timeout");
    Tmf630ListQueryReporter reporter = new Tmf630ListQueryReporter(List.of(new Throwing()));
    LongSupplier count = failing(timeout);

    assertSame(
        timeout,
        assertThrows(RuntimeException.class, () -> reporter.timeTotalCount("Order", count)));
  }

  @Test
  @DisplayName("without listeners the count just runs, and the interface's defaults do nothing")
  void nobodyListens() {
    assertEquals(5L, Tmf630ListQueryReporter.NONE.timeTotalCount("Order", () -> 5L));
    Tmf630ListQueryReporter silent =
        new Tmf630ListQueryReporter(List.of(new Tmf630ListQueryListener() {}));
    silent.sortedOnUndeclaredPath("Order");
    assertEquals(6L, silent.timeTotalCount("Order", () -> 6L));
  }

  private static LongSupplier sleeping(long millis, long total) {
    return () -> {
      long end = System.nanoTime() + Duration.ofMillis(millis).toNanos();
      while (System.nanoTime() < end) {
        Thread.onSpinWait();
      }
      return total;
    };
  }

  private static LongSupplier failing(RuntimeException exception) {
    return () -> {
      throw exception;
    };
  }

  private static final class Heard implements Tmf630ListQueryListener {
    private final List<String> events = new ArrayList<>();
    private Duration duration;

    @Override
    public void totalCounted(String entity, Duration duration, boolean failed) {
      this.duration = duration;
      events.add(entity + " failed=" + failed);
    }

    @Override
    public void sortedOnUndeclaredPath(String entity) {
      events.add(entity + " undeclared sort");
    }
  }

  private static final class Throwing implements Tmf630ListQueryListener {
    @Override
    public void totalCounted(String entity, Duration duration, boolean failed) {
      throw new IllegalArgumentException("broken listener");
    }

    @Override
    public void sortedOnUndeclaredPath(String entity) {
      throw new IllegalArgumentException("broken listener");
    }
  }
}
