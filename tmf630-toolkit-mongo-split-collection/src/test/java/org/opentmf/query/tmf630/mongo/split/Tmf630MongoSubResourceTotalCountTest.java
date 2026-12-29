package org.opentmf.query.tmf630.mongo.split;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentmf.query.tmf630.listquery.Tmf630ListQueryListener;
import org.opentmf.query.tmf630.mongo.split.it.MongoSplitOrder;
import org.opentmf.query.tmf630.mongo.split.it.MongoSplitOrderItemSubController;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/** The total count of a MongoDB child list, told to the application's listeners. */
class Tmf630MongoSubResourceTotalCountTest {

  private static final String CHILDREN = "split_order_item";
  private static final PageRequest PAGE = PageRequest.of(0, 10);

  private final MongoOperations mongo = mock(MongoOperations.class);
  private final List<String> events = new ArrayList<>();
  private final Tmf630ListQueryListener listener =
      new Tmf630ListQueryListener() {
        @Override
        public void totalCounted(String entity, Duration duration, boolean failed) {
          events.add(entity + " failed=" + failed);
        }
      };
  private MongoSplitEntityRegistry registry;

  @BeforeEach
  void setUp() {
    registry = new MongoSplitEntityRegistry();
    registry.registerIfBacked(MongoSplitOrder.class);
    when(mongo.count(any(Query.class), eq(CHILDREN))).thenReturn(4L);
    when(mongo.find(any(Query.class), eq(Document.class), eq(CHILDREN))).thenReturn(List.of());
  }

  @Test
  @DisplayName("Spring hands the listeners to a subclass whose constructor knows nothing of them")
  void timedOncePerListByParentAndField() {
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context.registerBean(MongoOperations.class, () -> mongo);
      context.registerBean(MongoSplitEntityRegistry.class, () -> registry);
      context.registerBean(Tmf630ListQueryListener.class, () -> listener);
      context.registerBeanDefinition(
          "controller",
          BeanDefinitionBuilder.genericBeanDefinition(MongoSplitOrderItemSubController.class)
              .getBeanDefinition());
      context.refresh();

      Page<?> page =
          context.getBean(MongoSplitOrderItemSubController.class).listChildren("R1", PAGE);

      assertThat(page.getTotalElements()).isEqualTo(4);
      assertThat(events).containsExactly("MongoSplitOrder.items failed=false");
      verify(mongo, times(1)).count(any(Query.class), eq(CHILDREN));
      verify(mongo, times(1)).find(any(Query.class), eq(Document.class), eq(CHILDREN));
      verifyNoMoreInteractions(mongo);
    }
  }

  @Test
  @DisplayName("a failed count is reported as failed and rethrown unchanged")
  void aFailedCountIsReportedAndRethrown() {
    QueryTimeoutException timeout = new QueryTimeoutException("maxTimeMS");
    when(mongo.count(any(Query.class), eq(CHILDREN))).thenThrow(timeout);
    MongoSplitOrderItemSubController controller =
        new MongoSplitOrderItemSubController(mongo, registry);
    controller.setListQueryListeners(List.of(listener));

    assertThatThrownBy(() -> controller.listChildren("R1", PAGE)).isSameAs(timeout);

    assertThat(events).containsExactly("MongoSplitOrder.items failed=true");
  }

  @Test
  @DisplayName("without listeners the child list answers as before")
  void answersWithoutListeners() {
    MongoSplitOrderItemSubController controller =
        new MongoSplitOrderItemSubController(mongo, registry);

    assertThat(controller.listChildren("R1", PAGE).getTotalElements()).isEqualTo(4);
    assertThat(events).isEmpty();
  }
}
