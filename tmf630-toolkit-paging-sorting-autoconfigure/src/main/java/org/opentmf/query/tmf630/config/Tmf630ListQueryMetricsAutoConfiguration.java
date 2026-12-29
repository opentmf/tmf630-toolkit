package org.opentmf.query.tmf630.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.opentmf.query.tmf630.listquery.Tmf630ListQueryListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

/**
 * Contributes the {@link Tmf630ListQueryListener} that records the queries behind the toolkit's
 * own lists as Micrometer meters. Without Micrometer there is no such bean; without a {@code
 * MeterRegistry} bean it records nothing.
 *
 * @since 3.7.0
 */
@AutoConfiguration
@ConditionalOnClass(MeterRegistry.class)
public class Tmf630ListQueryMetricsAutoConfiguration {

  @Bean
  Tmf630ListQueryListener tmf630ListQueryMetrics(ObjectProvider<MeterRegistry> registry) {
    return new Tmf630ListQueryMetrics(registry);
  }
}
