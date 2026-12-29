package org.opentmf.query.tmf630.jpa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentmf.query.tmf630.jpa.it.NamedEntity;
import org.opentmf.query.tmf630.jpa.it.SortableParent;
import org.opentmf.query.tmf630.jpa.it.SortableParentRepository;
import org.opentmf.query.tmf630.paging.TmfSort;
import org.opentmf.query.tmf630.paging.TmfSortTerm;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

/** The total-count query of a JPA correlated-sort list, timed by entity on a real database. */
@SpringBootTest(
    classes = {Tmf630JpaTotalCountMeterIT.TestApp.class, Tmf630JpaTotalCountMeterIT.Meters.class},
    properties = {
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.jpa.show-sql=false",
      "spring.jpa.properties.hibernate.session_factory.statement_inspector="
          + "org.opentmf.query.tmf630.jpa.Tmf630JpaTotalCountMeterIT$Statements",
      "spring.datasource.url=${tmf630.sql.it.datasource.url:jdbc:tc:postgresql:18.1-alpine:///db}",
      "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver"
    })
@ActiveProfiles("test")
class Tmf630JpaTotalCountMeterIT {

  private static final String TIMER = "opentmf.tmf630.total.count.query";
  private static final PageRequest PAGE = PageRequest.of(0, 1);
  private static final TmfSort BY_PRICE =
      new TmfSort(
          List.of(
              new TmfSortTerm(
                  Sort.Direction.ASC,
                  TmfSortTerm.Kind.SIMPLE_RICH,
                  "characteristics[name=price].value")));

  @Autowired private Tmf630JpaCorrelatedSortExecutor executor;
  @Autowired private EntityManager entityManager;
  @Autowired private SortableParentRepository repository;
  @Autowired private MeterRegistry meters;

  @BeforeEach
  void seed() {
    Statements.failCounts = false;
    repository.deleteAll();
    repository.saveAll(List.of(parent("Alpha", "300"), parent("Beta", "100")));
    meters.clear();
    Statements.SENT.clear();
  }

  @Test
  @DisplayName("each list is timed once, by the entity's name")
  void timedOncePerList() {
    Page<SortableParent> page = executor.findAll(SortableParent.class, null, BY_PRICE, PAGE);
    executor.findAll(SortableParent.class, null, TmfSort.empty(), PAGE);

    assertThat(page.getTotalElements()).isEqualTo(2);
    Timer timer = timer("success");
    assertThat(timer.count()).isEqualTo(2);
    assertThat(timer.totalTime(TimeUnit.NANOSECONDS)).isPositive();
    assertThat(opentmfMeters()).hasSize(1);
  }

  @Test
  @DisplayName("an entity that names itself is timed under that name")
  void timedByTheConfiguredName() {
    executor.findAll(NamedEntity.class, null, TmfSort.empty(), PAGE);

    assertThat(meters.get(TIMER).tag("entity", "Renamed").timer().count()).isEqualTo(1);
  }

  @Test
  @DisplayName("a count the database stops is timed as an error and fails the list as before")
  void aFailedCountIsTimedAndRethrown() {
    Statements.failCounts = true;

    assertThatThrownBy(() -> executor.findAll(SortableParent.class, null, BY_PRICE, PAGE))
        .rootCause()
        .hasMessageContaining("division by zero");

    assertThat(timer("error").count()).isEqualTo(1);
    assertThat(opentmfMeters()).hasSize(1);
  }

  @Test
  @DisplayName("the statements are those of an executor nobody listens to: the page and its count")
  void sendsTheSameStatements() {
    executor.findAll(SortableParent.class, null, BY_PRICE, PAGE);
    List<String> metered = List.copyOf(Statements.SENT);
    Statements.SENT.clear();
    new Tmf630JpaCorrelatedSortExecutor(entityManager, false)
        .findAll(SortableParent.class, null, BY_PRICE, PAGE);

    assertThat(metered).hasSize(2).isEqualTo(Statements.SENT);
    assertThat(metered.get(1)).startsWith("select count(");
  }

  private Timer timer(String outcome) {
    return meters.get(TIMER).tag("entity", "SortableParent").tag("outcome", outcome).timer();
  }

  private List<Meter> opentmfMeters() {
    return meters.getMeters().stream()
        .filter(meter -> meter.getId().getName().startsWith("opentmf."))
        .toList();
  }

  private static SortableParent parent(String name, String price) {
    SortableParent parent = new SortableParent();
    parent.setName(name);
    parent.addCharacteristic("price", price);
    return parent;
  }

  /** Records what Hibernate sends; on demand turns a count into a statement that fails. */
  public static class Statements implements StatementInspector {
    static final List<String> SENT = Collections.synchronizedList(new ArrayList<>());
    static volatile boolean failCounts;

    @Override
    public String inspect(String sql) {
      SENT.add(sql);
      return failCounts && sql.startsWith("select count(") ? "select 1/0" : sql;
    }
  }

  @TestConfiguration
  static class Meters {
    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }
  }

  @SpringBootApplication
  static class TestApp {}
}
