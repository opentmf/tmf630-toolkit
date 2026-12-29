package org.opentmf.query.tmf630.mongo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.PathBuilder;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentmf.query.tmf630.paging.TmfSort;
import org.opentmf.query.tmf630.paging.TmfSortTerm;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.mongodb.autoconfigure.MongoClientSettingsBuilderCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;

/** The total-count query of a MongoDB correlated-sort list, timed by entity on a real database. */
@SpringBootTest(
    classes = {
      Tmf630MongoTotalCountMeterIT.TestApp.class,
      Tmf630MongoTotalCountMeterIT.Meters.class
    })
@Testcontainers
class Tmf630MongoTotalCountMeterIT {

  private static final String TIMER = "opentmf.tmf630.total.count.query";
  private static final PageRequest PAGE = PageRequest.of(0, 1);
  private static final TmfSort BY_PRICE =
      new TmfSort(
          List.of(
              new TmfSortTerm(
                  Sort.Direction.ASC,
                  TmfSortTerm.Kind.JSONPATH,
                  "$.characteristic[?(@.name == 'price')].value")));

  @Container static final MongoDBContainer mongo = new MongoDBContainer("mongo:8.0.5");

  @DynamicPropertySource
  static void mongoProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.mongodb.uri", mongo::getReplicaSetUrl);
  }

  @Autowired private MongoTemplate mongoTemplate;
  @Autowired private Tmf630MongoCorrelatedSortExecutor executor;
  @Autowired private MeterRegistry meters;
  @Autowired private Commands commands;

  @BeforeEach
  void seed() {
    mongoTemplate.dropCollection(Product.class);
    mongoTemplate.insertAll(
        List.of(
            new Product("1", List.of(new Characteristic("price", 20))),
            new Product("2", List.of(new Characteristic("price", 18)))));
    meters.clear();
    commands.pipelines.clear();
  }

  @Test
  @DisplayName("each list is timed once, by the document class")
  void timedOncePerList() {
    Page<Product> page = executor.findAll(Product.class, null, BY_PRICE, PAGE);
    executor.findAll(Product.class, null, TmfSort.empty(), PAGE);

    assertThat(page.getTotalElements()).isEqualTo(2);
    Timer timer = meters.get(TIMER).tag("entity", "Product").tag("outcome", "success").timer();
    assertThat(timer.count()).isEqualTo(2);
    assertThat(timer.totalTime(TimeUnit.NANOSECONDS)).isPositive();
    assertThat(opentmfMeters()).hasSize(1);
  }

  @Test
  @DisplayName("a count the database refuses is timed as an error and fails the list as before")
  void aFailedCountIsTimedAndRethrown() {
    // valid for Java, unknown to MongoDB's PCRE; the count is the first query to carry it
    Predicate refused = new PathBuilder<>(Product.class, "product").getString("id")
        .matches("\\p{javaLowerCase}");

    assertThatThrownBy(() -> executor.findAll(Product.class, refused, BY_PRICE, PAGE))
        .isInstanceOf(DataAccessException.class);

    assertThat(meters.get(TIMER).tag("entity", "Product").tag("outcome", "error").timer().count())
        .isEqualTo(1);
    assertThat(opentmfMeters()).hasSize(1);
    assertThat(commands.pipelines).hasSize(1);
  }

  @Test
  @DisplayName("the commands are those of an executor nobody listens to: the count and the page")
  void sendsTheSameCommands() {
    executor.findAll(Product.class, null, BY_PRICE, PAGE);
    List<String> metered = List.copyOf(commands.pipelines);
    commands.pipelines.clear();
    new Tmf630MongoCorrelatedSortExecutor(mongoTemplate, "name")
        .findAll(Product.class, null, BY_PRICE, PAGE);

    assertThat(metered).hasSize(2).isEqualTo(commands.pipelines);
    assertThat(metered.get(0)).contains("$count");
  }

  private List<Meter> opentmfMeters() {
    return meters.getMeters().stream()
        .filter(meter -> meter.getId().getName().startsWith("opentmf."))
        .toList();
  }

  /** The aggregation pipelines the driver sends. */
  static class Commands implements CommandListener {
    private final List<String> pipelines = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void commandStarted(CommandStartedEvent event) {
      if ("aggregate".equals(event.getCommandName())) {
        pipelines.add(event.getCommand().getArray("pipeline").toString());
      }
    }
  }

  @TestConfiguration
  static class Meters {
    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }

    @Bean
    Commands commands() {
      return new Commands();
    }

    @Bean
    MongoClientSettingsBuilderCustomizer recordCommands(Commands commands) {
      return settings -> settings.addCommandListener(commands);
    }
  }

  @SpringBootApplication
  static class TestApp {}
}
