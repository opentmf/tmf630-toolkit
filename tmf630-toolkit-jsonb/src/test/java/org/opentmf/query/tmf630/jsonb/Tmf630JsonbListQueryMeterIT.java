package org.opentmf.query.tmf630.jsonb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentmf.query.tmf630.exception.TmfPagingException;
import org.opentmf.query.tmf630.jsonb.it.DeclaredMessage;
import org.opentmf.query.tmf630.jsonb.it.DeclaredMessageRow;
import org.opentmf.query.tmf630.jsonb.it.SplitOrderItemSubController;
import org.opentmf.query.tmf630.paging.TmfSort;
import org.opentmf.query.tmf630.paging.TmfSortTerm;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * The meters of a JSONB list on a real database: the total-count query of the filter executor and
 * of a split collection's child list, and the lists sorted on a path no declared column serves
 * ({@link DeclaredMessageRow} declares {@code sendTime} and {@code owner}, not {@code state}).
 */
@SpringBootTest(
    classes = {
      Tmf630JsonbListQueryMeterIT.TestApp.class,
      Tmf630JsonbListQueryMeterIT.Meters.class
    },
    properties = {
      "spring.jpa.hibernate.ddl-auto=none",
      "spring.jpa.show-sql=false",
      "spring.datasource.url=${tmf630.sql.it.datasource.url:jdbc:tc:postgresql:18.1-alpine:///db}",
      "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver"
    })
@ActiveProfiles("test")
class Tmf630JsonbListQueryMeterIT {

  private static final String TIMER = "opentmf.tmf630.total.count.query";
  private static final String SORTS = "opentmf.tmf630.jsonb.undeclared.sorts";
  private static final PageRequest PAGE = PageRequest.of(0, 1);
  private static final TmfSort UNSORTED = TmfSort.empty();
  private static final JsonbClause SENT = JsonbClause.of("payload->>'state' = ?", "SENT");

  @Autowired private JdbcClient jdbc;
  @Autowired private Tmf630JsonbFilterExecutor executor;
  @Autowired private SplitOrderItemSubController children;
  @Autowired private JsonbEntityRegistry registry;
  @Autowired private JsonbSortBuilder sortBuilder;
  @Autowired private ObjectMapper mapper;
  @Autowired private MeterRegistry meters;
  @Autowired private Statements statements;

  @BeforeEach
  void seed() {
    statements.failCounts = false;
    for (String sql :
        List.of(
            "DROP TABLE IF EXISTS declared_message CASCADE",
            "DROP TABLE IF EXISTS split_order_item CASCADE",
            "CREATE TABLE declared_message (id text PRIMARY KEY, payload jsonb NOT NULL,"
                + " sent_at timestamptz, owner text)",
            "INSERT INTO declared_message (id, payload, owner) VALUES"
                + " ('a', '{\"id\":\"a\",\"owner\":\"x\",\"state\":\"SENT\"}', 'x'),"
                + " ('b', '{\"id\":\"b\",\"owner\":\"y\",\"state\":\"SENT\"}', 'y')",
            "CREATE TABLE split_order_item (parent_id text NOT NULL, item_id text NOT NULL,"
                + " item_order int NOT NULL, payload jsonb NOT NULL)",
            "INSERT INTO split_order_item VALUES ('P', 'i-1', 0, '{\"id\":\"i-1\"}'),"
                + " ('P', 'i-2', 1, '{\"id\":\"i-2\"}')")) {
      jdbc.sql(sql).update();
    }
    meters.clear();
    statements.sent.clear();
  }

  @Test
  @DisplayName("each list is timed once, by the row entity's name")
  void timedOncePerList() {
    Page<DeclaredMessage> page = list(executor, SENT, UNSORTED);
    list(executor, null, UNSORTED);

    assertThat(page.getTotalElements()).isEqualTo(2);
    Timer timer = timer("DeclaredMessageRow", "success");
    assertThat(timer.count()).isEqualTo(2);
    assertThat(timer.totalTime(TimeUnit.NANOSECONDS)).isPositive();
    assertThat(opentmfMeters()).hasSize(1);
  }

  @Test
  @DisplayName("a child list is timed by its parent's row entity and field")
  void aChildListIsTimed() {
    assertThat(children.listChildren("P", PAGE).getTotalElements()).isEqualTo(2);
    assertThat(children.listChildren("nobody", PAGE).getTotalElements()).isZero();

    assertThat(timer("SplitOrderRow.items", "success").count()).isEqualTo(2);
    assertThat(opentmfMeters()).hasSize(1);
  }

  @Test
  @DisplayName("a count that fails is timed as an error and rethrown unchanged")
  void aFailedCountIsTimedAndRethrown() {
    statements.failCounts = true;

    assertThatThrownBy(() -> list(executor, SENT, UNSORTED)).isSameAs(Statements.TIMEOUT);
    assertThatThrownBy(() -> children.listChildren("P", PAGE)).isSameAs(Statements.TIMEOUT);

    assertThat(timer("DeclaredMessageRow", "error").count()).isEqualTo(1);
    assertThat(timer("SplitOrderRow.items", "error").count()).isEqualTo(1);
    assertThat(opentmfMeters()).hasSize(2);
  }

  @Test
  @DisplayName("a list sorted on an undeclared path is counted once, whatever its terms")
  void countsListsSortedOnAnUndeclaredPath() {
    list(executor, null, sort(plain("state")));
    assertThat(undeclaredSorts()).isEqualTo(1);
    list(executor, null, sort(plain("owner"), plain("state"), plain("id")));
    assertThat(undeclaredSorts()).isEqualTo(2);
    list(executor, null, sort(rich("notes[*].text")));
    assertThat(undeclaredSorts()).isEqualTo(3);
  }

  @Test
  @DisplayName("a declared path, no sort at all and a filter on an undeclared path are not counted")
  void doesNotCountWhatIsNotAnUndeclaredSort() {
    list(executor, null, sort(plain("sendTime"), plain("owner")));
    list(executor, SENT, UNSORTED);
    list(executor, SENT, null);

    assertThat(meters.find(SORTS).counters()).isEmpty();
  }

  @Test
  @DisplayName("a sort the toolkit refuses sends nothing, so nothing is counted or timed")
  void aRefusedSortIsNotCounted() {
    TmfSort refused = sort(rich("$.state"));

    assertThatThrownBy(() -> list(executor, null, refused)).isInstanceOf(TmfPagingException.class);

    assertThat(opentmfMeters()).isEmpty();
    assertThat(statements.sent).isEmpty();
  }

  @Test
  @DisplayName("the statements are those of an executor nobody listens to: the page and its count")
  void sendsTheSameStatements() {
    list(executor, SENT, sort(plain("state")));
    List<String> metered = List.copyOf(statements.sent);
    statements.sent.clear();
    list(
        new Tmf630JsonbFilterExecutor(jdbc, mapper, registry, sortBuilder),
        SENT,
        sort(plain("state")));

    assertThat(metered).hasSize(2).isEqualTo(statements.sent);
    assertThat(metered.get(1))
        .isEqualTo("SELECT COUNT(*) FROM declared_message WHERE payload->>'state' = ?");
  }

  private static Page<DeclaredMessage> list(
      Tmf630JsonbFilterExecutor executor, JsonbClause where, TmfSort sort) {
    return executor.findAll(
        DeclaredMessage.class,
        where,
        sort,
        PAGE,
        field -> "sendTime".equals(field) ? OffsetDateTime.class : String.class);
  }

  private static TmfSort sort(TmfSortTerm... terms) {
    return new TmfSort(List.of(terms));
  }

  private static TmfSortTerm plain(String field) {
    return new TmfSortTerm(Sort.Direction.ASC, TmfSortTerm.Kind.PLAIN, field);
  }

  private static TmfSortTerm rich(String path) {
    return new TmfSortTerm(Sort.Direction.ASC, TmfSortTerm.Kind.JSONPATH, path);
  }

  private Timer timer(String entity, String outcome) {
    return meters.get(TIMER).tag("entity", entity).tag("outcome", outcome).timer();
  }

  private double undeclaredSorts() {
    Counter counter = meters.get(SORTS).tag("entity", "DeclaredMessageRow").counter();
    return counter.count();
  }

  private List<Meter> opentmfMeters() {
    return meters.getMeters().stream()
        .filter(meter -> meter.getId().getName().startsWith("opentmf."))
        .toList();
  }

  /** Records each statement of the application's {@link JdbcClient}; on demand fails a count. */
  static class Statements implements BeanPostProcessor {
    static final QueryTimeoutException TIMEOUT = new QueryTimeoutException("statement timeout");

    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean failCounts;

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
      if (!(bean instanceof JdbcClient client)) {
        return bean;
      }
      return Proxy.newProxyInstance(
          JdbcClient.class.getClassLoader(),
          new Class<?>[] {JdbcClient.class},
          (proxy, method, args) -> {
            if ("sql".equals(method.getName())) {
              String sql = (String) args[0];
              sent.add(sql);
              if (failCounts && sql.startsWith("SELECT COUNT(*)")) {
                throw TIMEOUT;
              }
            }
            try {
              return method.invoke(client, args);
            } catch (InvocationTargetException e) {
              throw e.getCause();
            }
          });
    }
  }

  @TestConfiguration
  static class Meters {
    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }

    @Bean
    static Statements statements() {
      return new Statements();
    }
  }

  @SpringBootApplication
  static class TestApp {
    @Bean
    ObjectMapper objectMapper() {
      return new ObjectMapper();
    }
  }
}
