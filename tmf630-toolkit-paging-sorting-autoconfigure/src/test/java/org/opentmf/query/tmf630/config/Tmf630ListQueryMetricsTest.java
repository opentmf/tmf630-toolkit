package org.opentmf.query.tmf630.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentmf.query.tmf630.listquery.Tmf630ListQueryListener;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** The Micrometer half of {@link Tmf630ListQueryListener}, as the auto-configuration wires it. */
class Tmf630ListQueryMetricsTest {

  private static final String TIMER = "opentmf.tmf630.total.count.query";
  private static final String SORTS = "opentmf.tmf630.jsonb.undeclared.sorts";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(toolkit()));

  /** The toolkit's own auto-configurations, as its imports file lists them. */
  private static Class<?>[] toolkit() {
    return ImportCandidates.load(
            AutoConfiguration.class,
            Tmf630ListQueryMetricsTest.class.getClassLoader())
        .getCandidates()
        .stream()
        .filter(name -> name.startsWith("org.opentmf.") && name.contains("ListQuery"))
        .map(Tmf630ListQueryMetricsTest::load)
        .toArray(Class<?>[]::new);
  }

  private static Class<?> load(String name) {
    try {
      return Class.forName(name);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName("a count is timed by entity and outcome; nothing is registered before the first one")
  void timesByEntityAndOutcome() {
    runner
        .withUserConfiguration(OneRegistry.class)
        .run(
            context -> {
              MeterRegistry meters = context.getBean(MeterRegistry.class);
              assertThat(meters.getMeters()).isEmpty();

              count(context, "Order", 30, false);
              count(context, "Order", 10, false);
              count(context, "Order", 5000, true);

              Timer counted =
                  meters.get(TIMER).tag("entity", "Order").tag("outcome", "success").timer();
              assertThat(counted.count()).isEqualTo(2);
              assertThat(counted.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(40);
              assertThat(counted.max(TimeUnit.MILLISECONDS)).isEqualTo(30);
              Timer failed =
                  meters.get(TIMER).tag("entity", "Order").tag("outcome", "error").timer();
              assertThat(failed.count()).isEqualTo(1);
              assertThat(failed.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(5000);
              assertThat(meters.getMeters()).hasSize(2);
              assertThat(counted.getId().getTags())
                  .extracting(Tag::getKey)
                  .containsExactly("entity", "outcome");
              assertThat(counted.takeSnapshot().histogramCounts()).isEmpty();
              assertThat(counted.takeSnapshot().percentileValues()).isEmpty();
            });
  }

  @Test
  @DisplayName("a list sorted on an undeclared path is counted by entity")
  void countsUndeclaredSorts() {
    runner
        .withUserConfiguration(OneRegistry.class)
        .run(
            context -> {
              listener(context).sortedOnUndeclaredPath("OrderRow");
              listener(context).sortedOnUndeclaredPath("OrderRow");

              MeterRegistry meters = context.getBean(MeterRegistry.class);
              assertThat(meters.get(SORTS).tag("entity", "OrderRow").counter().count())
                  .isEqualTo(2.0);
              assertThat(meters.getMeters()).hasSize(1);
            });
  }

  @Test
  @DisplayName("no registry: the context starts and a list is reported to nobody")
  void silentWithoutARegistry() {
    runner.run(
        context -> {
          assertThat(context).hasNotFailed();
          count(context, "Order", 10, false);
          listener(context).sortedOnUndeclaredPath("OrderRow");
          assertThat(context).doesNotHaveBean(MeterRegistry.class);
        });
  }

  @Test
  @DisplayName("several registries and no primary: nothing is recorded and nothing fails")
  void silentWithSeveralRegistries() {
    runner
        .withUserConfiguration(TwoRegistries.class)
        .run(
            context -> {
              count(context, "Order", 10, false);
              listener(context).sortedOnUndeclaredPath("OrderRow");
              assertThat(context.getBeansOfType(MeterRegistry.class).values())
                  .hasSize(2)
                  .allSatisfy(meters -> assertThat(meters.getMeters()).isEmpty());
            });
  }

  @Test
  @DisplayName("several registries, one primary: the primary records")
  void recordsInThePrimaryRegistry() {
    runner
        .withUserConfiguration(PrimaryRegistry.class)
        .run(
            context -> {
              count(context, "Order", 10, false);
              assertThat(context.getBean("main", MeterRegistry.class).get(TIMER).timer().count())
                  .isEqualTo(1);
              assertThat(context.getBean("other", MeterRegistry.class).getMeters()).isEmpty();
            });
  }

  @Test
  @DisplayName("the registry is looked up on the first list, so it may itself need the listener")
  void looksTheRegistryUpLate() {
    runner
        .withUserConfiguration(RegistryNeedingTheListener.class)
        .run(
            context -> {
              count(context, "Order", 10, false);
              assertThat(context.getBean(MeterRegistry.class).get(TIMER).timer().count())
                  .isEqualTo(1);
            });
  }

  @Test
  @DisplayName("without Micrometer on the class path there is no listener and the context starts")
  void absentWithoutMicrometer() {
    runner
        .withClassLoader(new FilteredClassLoader("io.micrometer.core"))
        .run(
            context ->
                assertThat(context)
                    .hasNotFailed()
                    .doesNotHaveBean(Tmf630ListQueryListener.class));
  }

  private static void count(
      ApplicationContext context, String entity, long millis, boolean failed) {
    listener(context).totalCounted(entity, Duration.ofMillis(millis), failed);
  }

  private static Tmf630ListQueryListener listener(ApplicationContext context) {
    List<Tmf630ListQueryListener> all =
        context.getBeanProvider(Tmf630ListQueryListener.class).orderedStream().toList();
    assertThat(all).as("the auto-configured listener").hasSize(1);
    return all.get(0);
  }

  @Configuration(proxyBeanMethods = false)
  static class OneRegistry {
    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class RegistryNeedingTheListener {
    @Bean
    MeterRegistry meterRegistry(Tmf630ListQueryListener listener) {
      assertThat(listener).isNotNull();
      return new SimpleMeterRegistry();
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class TwoRegistries {
    @Bean
    MeterRegistry main() {
      return new SimpleMeterRegistry();
    }

    @Bean
    MeterRegistry other() {
      return new SimpleMeterRegistry();
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class PrimaryRegistry {
    @Bean
    @Primary
    MeterRegistry main() {
      return new SimpleMeterRegistry();
    }

    @Bean
    MeterRegistry other() {
      return new SimpleMeterRegistry();
    }
  }
}
