package org.opentmf.query.tmf630.jsonb;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.opentmf.query.tmf630.filtering.FieldAllowlistProvider;
import org.opentmf.query.tmf630.filtering.OperatorRegistry;
import org.opentmf.query.tmf630.filtering.ParamKeyParser;
import org.opentmf.query.tmf630.filtering.Tmf630FilterParser;
import org.opentmf.query.tmf630.filtering.Tmf630FilterRootLocator;
import org.opentmf.query.tmf630.filtering.config.Tmf630FilterSettings;
import org.opentmf.query.tmf630.filtering.predicate.FieldPathResolver;
import org.opentmf.query.tmf630.filtering.predicate.JacksonEnumTextReader;
import org.opentmf.query.tmf630.filtering.predicate.PredicateFactory;
import org.opentmf.query.tmf630.filtering.predicate.ValueConverter;
import org.opentmf.query.tmf630.listquery.Tmf630ListQueryListener;
import org.opentmf.query.tmf630.paging.config.Tmf630PagingSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.support.DefaultFormattingConversionService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.ObjectMapper;

/**
 * Auto-config for the JSONB backend: registers the {@link JsonbEntityRegistry}, populated by
 * scanning the JPA {@link EntityManagerFactory}'s metamodel for {@link Tmf630JsonbBacked}
 * entities, and hangs the predicate, split-collection and correlated-sort machinery off it.
 * Deliberately framework-neutral — depends only on
 * the JPA specification ({@code jakarta.persistence.EntityManager} /
 * {@code EntityManagerFactory} / metamodel) and never on any specific JPA
 * implementation. Zero {@code org.hibernate.*} or provider-specific imports.
 *
 * <p>The {@link EntityManagerFactory} lookup uses {@link ObjectProvider} rather than a
 * direct injection with {@link ConditionalOnBean}. {@code ObjectProvider.getIfAvailable()}
 * resolves the bean at instantiation time, by which point all auto-configs (including
 * the JPA provider's own) have already registered their bean definitions. That means
 * no {@code afterName} ordering hint is required — Spring's own dependency resolution
 * picks up the EMF whenever the JPA provider defines it, without us naming any
 * specific implementation class.
 */
@AutoConfiguration(
    afterName = "org.opentmf.query.tmf630.filtering.Tmf630AttributeFilteringAutoConfiguration")
@ConditionalOnClass({EntityManager.class, Tmf630JsonbBacked.class})
@EnableConfigurationProperties(Tmf630JsonbProperties.class)
public class Tmf630JsonbAutoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(Tmf630JsonbAutoConfiguration.class);

  @Bean
  @ConditionalOnMissingBean
  public JsonbEntityRegistry tmf630JsonbEntityRegistry(
      ObjectProvider<EntityManagerFactory> entityManagerFactoryProvider) {
    JsonbEntityRegistry registry = new JsonbEntityRegistry();
    EntityManagerFactory entityManagerFactory = entityManagerFactoryProvider.getIfAvailable();
    if (entityManagerFactory == null) {
      log.debug(
          "tmf630-jsonb: no EntityManagerFactory bean available; registry stays empty. "
              + "This is expected for services that add the module to the classpath "
              + "without yet configuring JPA.");
      return registry;
    }
    for (EntityType<?> entityType : entityManagerFactory.getMetamodel().getEntities()) {
      Class<?> javaType = entityType.getJavaType();
      if (javaType.isAnnotationPresent(Tmf630JsonbBacked.class)) {
        JsonbEntityMetadata metadata = JsonbEntityMetadata.of(javaType);
        registry.register(metadata);
        if (log.isInfoEnabled()) {
          JsonbAuditColumns audit = metadata.auditColumns();
          log.info(
              "tmf630-jsonb: registered {} (domain={}, payload={}, audit=[createdDate={}, "
                  + "lastModifiedDate={}, createdBy={}, lastModifiedBy={}, version={}])",
              javaType.getSimpleName(),
              metadata.domainType().getSimpleName(),
              metadata.payloadField(),
              audit.createdDateField().orElse("-"),
              audit.lastModifiedDateField().orElse("-"),
              audit.createdByField().orElse("-"),
              audit.lastModifiedByField().orElse("-"),
              audit.versionField().orElse("-"));
        }
      }
    }
    if (registry.all().isEmpty()) {
      log.debug(
          "tmf630-jsonb: no @Tmf630JsonbBacked entities found; module is inert until "
              + "an entity opts in.");
    }
    return registry;
  }

  @Bean
  @ConditionalOnMissingBean
  public JsonbPathExtractor tmf630JsonbPathExtractor() {
    return new JsonbPathExtractor("payload");
  }

  @Bean
  @ConditionalOnMissingBean
  public JsonbPredicateFactory tmf630JsonbPredicateFactory(
      JsonbPathExtractor extractor,
      ObjectProvider<Tmf630FilterSettings> filterSettings,
      ObjectProvider<ObjectMapper> objectMapper,
      Tmf630JsonbProperties properties) {
    Tmf630FilterSettings settings = filterSettings.getIfAvailable();
    boolean regexEnabled = settings != null && settings.regexEnabled();
    // The service's mapper writes the payloads, so it decides an enum's stored form; without
    // one the factory falls back to a default mapper.
    return new JsonbPredicateFactory(
        extractor,
        settings != null ? settings.isnullSemantics() : null,
        regexEnabled,
        objectMapper.getIfAvailable(),
        properties.getEquality(),
        properties.getCastMode());
  }

  @Bean
  @ConditionalOnMissingBean
  public JsonbJsonPathTranslator tmf630JsonbJsonPathTranslator(
      JsonbPathExtractor extractor,
      ObjectProvider<Tmf630FilterSettings> filterSettings,
      Tmf630JsonbProperties properties) {
    Tmf630FilterSettings settings = filterSettings.getIfAvailable();
    boolean regexEnabled = settings != null && settings.regexEnabled();
    return new JsonbJsonPathTranslator(
        extractor,
        "payload",
        regexEnabled,
        settings != null ? settings.isnullSemantics() : null,
        maxRegexLength(settings, properties));
  }

  /** The {@code =~} cap: none by default; the core's {@code regex.max-length} when opted in. */
  private static int maxRegexLength(
      Tmf630FilterSettings settings, Tmf630JsonbProperties properties) {
    if (!properties.isApplyRegexMaxLength()) {
      return JsonbJsonPathTranslator.NO_REGEX_LENGTH_CAP;
    }
    return settings != null
        ? settings.limits().maxRegexLength()
        : JsonbJsonPathTranslator.DEFAULT_MAX_REGEX_LENGTH;
  }

  @Bean
  @ConditionalOnMissingBean
  public JsonbSplitAwareFilterTranslator tmf630JsonbSplitAwareFilterTranslator(
      JsonbJsonPathTranslator delegate, JsonbEntityRegistry registry) {
    return new JsonbSplitAwareFilterTranslator(delegate, registry);
  }

  @Bean
  @ConditionalOnMissingBean
  public JsonbSortBuilder tmf630JsonbSortBuilder(
      JsonbPathExtractor extractor,
      ObjectProvider<Tmf630PagingSettings> pagingSettings,
      Tmf630JsonbProperties properties) {
    Tmf630PagingSettings settings = pagingSettings.getIfAvailable();
    boolean nullsLast = settings != null && settings.nullsLast();
    return new JsonbSortBuilder(extractor, nullsLast, properties.getCastMode());
  }

  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnBean(DataSource.class)
  public JdbcClient tmf630JsonbJdbcClient(DataSource dataSource) {
    return JdbcClient.create(dataSource);
  }

  /**
   * Under {@code opentmf.tmf630.jsonb.cast-mode=lenient} only, refuses to start on a PostgreSQL
   * older than 16, which the guarded read needs ({@code pg_input_is_valid}). The default,
   * {@code strict}, needs nothing beyond PostgreSQL 15. The check is replaceable, the requirement
   * is not: an application that replaces this bean and runs lenient below 16 starts, and then every
   * typed filter and sort fails with "function pg_input_is_valid does not exist".
   */
  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnProperty(prefix = "opentmf.tmf630.jsonb", name = "cast-mode", havingValue = "lenient")
  public Tmf630JsonbPostgresVersionCheck tmf630JsonbPostgresVersionCheck(
      ObjectProvider<JdbcClient> jdbcClient) {
    // The JdbcClient the executors query with, resolved when the check runs; without a single one
    // there is no database to check (and no executor can run either).
    return new Tmf630JsonbPostgresVersionCheck(
        () -> {
          JdbcClient jdbc = jdbcClient.getIfUnique();
          return jdbc == null
              ? Tmf630JsonbPostgresVersionCheck.MINIMUM_SERVER_VERSION_NUM
              : jdbc.sql("SELECT current_setting('server_version_num')::int")
                  .query(Integer.class)
                  .single();
        });
  }

  @Bean
  @ConditionalOnMissingBean
  public Tmf630JsonbFilterExecutor tmf630JsonbFilterExecutor(
      JdbcClient jdbcClient,
      ObjectProvider<ObjectMapper> objectMapper,
      JsonbEntityRegistry registry,
      JsonbSortBuilder sortBuilder,
      ObjectProvider<Tmf630ListQueryListener> listeners) {
    return new Tmf630JsonbFilterExecutor(
        jdbcClient,
        requireObjectMapper(objectMapper),
        registry,
        sortBuilder,
        listeners.orderedStream().toList());
  }

  /**
   * Finds the rows whose {@link Tmf630JsonbColumn declared columns} differ from their payload; a
   * service calls it in its tests (since 3.6.0).
   */
  @Bean
  @ConditionalOnMissingBean
  public Tmf630JsonbColumnCheck tmf630JsonbColumnCheck(
      JdbcClient jdbcClient, JsonbEntityRegistry registry) {
    return new Tmf630JsonbColumnCheck(jdbcClient, registry);
  }

  @Bean
  @ConditionalOnMissingBean
  public Tmf630JsonbWriteExecutor tmf630JsonbWriteExecutor(
      JdbcClient jdbcClient, ObjectProvider<ObjectMapper> objectMapper, JsonbEntityRegistry registry) {
    return new Tmf630JsonbWriteExecutor(jdbcClient, requireObjectMapper(objectMapper), registry);
  }

  @Bean
  @ConditionalOnMissingBean
  public Tmf630JsonbSplitChildCounter tmf630JsonbSplitChildCounter(
      JdbcClient jdbcClient, JsonbEntityRegistry registry) {
    return new Tmf630JsonbSplitChildCounter(jdbcClient, registry);
  }

  @Bean
  @ConditionalOnMissingBean
  public Tmf630JsonbVersionResolver tmf630JsonbVersionResolver(
      JdbcClient jdbcClient, ObjectProvider<ObjectMapper> objectMapper, JsonbEntityRegistry registry) {
    return new Tmf630JsonbVersionResolver(jdbcClient, requireObjectMapper(objectMapper), registry);
  }

  /**
   * The {@code @Tmf630JsonbFilter} URL-binding layer — active only when Spring MVC is on
   * the classpath AND a {@link Tmf630FilterSettings} bean exists. The settings-bean gate
   * is deliberate: the URL grammar the binding implements MUST run on the same settings
   * the rest of the application's TMF-630 filtering uses, and
   * {@code tmf630-toolkit-attribute-filtering-autoconfigure} exposes that bean out of the
   * box. Grammar collaborators ({@code ParamKeyParser}, {@code FieldPathResolver},
   * {@code ValueConverter}, allowlist) are reused from the application context when
   * present and constructed with identical defaults otherwise.
   */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(WebMvcConfigurer.class)
  @ConditionalOnBean(Tmf630FilterSettings.class)
  static class Tmf630JsonbUrlBindingConfiguration {

    /**
     * The QueryDSL terminal's acceptance decision for the JSONB terminal, an opt-in since 3.6.0
     * ({@code opentmf.tmf630.jsonb.querydsl-acceptance=true}; without it no such bean exists and
     * JSONB accepts what it accepted in 3.5.2): over the core's own {@code PredicateFactory} bean
     * (its regex switch and cap), the same field resolution, value conversion and allowlist as the
     * URL grammar.
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(
        prefix = "opentmf.tmf630.jsonb",
        name = "querydsl-acceptance",
        havingValue = "true")
    JsonbQuerydslAcceptance tmf630JsonbQuerydslAcceptance(
        Tmf630FilterSettings settings,
        ObjectProvider<FieldAllowlistProvider> allowlistProvider,
        ObjectProvider<FieldPathResolver> fieldPathResolver,
        ObjectProvider<ValueConverter> valueConverter,
        ObjectProvider<ObjectMapper> objectMapper,
        ObjectProvider<PredicateFactory> corePredicateFactory) {
      return new JsonbQuerydslAcceptance(
          settings,
          fieldPathResolver.getIfAvailable(FieldPathResolver::new),
          valueConverterOrDefault(valueConverter, objectMapper),
          corePredicateFactory.getIfAvailable(
              () -> JsonbQuerydslAcceptance.predicateFactoryFor(settings)),
          allowlistProvider.getIfAvailable(() -> rootEntity -> Set.of()));
    }

    @Bean
    @ConditionalOnMissingBean
    Tmf630JsonbClauseBuilder tmf630JsonbClauseBuilder(
        Tmf630FilterSettings settings,
        ObjectProvider<ParamKeyParser> keyParser,
        ObjectProvider<FieldAllowlistProvider> allowlistProvider,
        ObjectProvider<FieldPathResolver> fieldPathResolver,
        ObjectProvider<ValueConverter> valueConverter,
        ObjectProvider<ObjectMapper> objectMapper,
        JsonbPredicateFactory predicateFactory,
        JsonbSplitAwareFilterTranslator filterTranslator,
        Tmf630JsonbProperties properties,
        ObjectProvider<JsonbQuerydslAcceptance> acceptance) {
      Tmf630FilterParser parser =
          new Tmf630FilterParser(
              keyParser.getIfAvailable(
                  () -> new ParamKeyParser(new OperatorRegistry(), settings.implicitEqEnabled())),
              settings,
              allowlistProvider.getIfAvailable(() -> rootEntity -> Set.of()));
      return new Tmf630JsonbClauseBuilder(
              parser,
              settings,
              fieldPathResolver.getIfAvailable(FieldPathResolver::new),
              valueConverterOrDefault(valueConverter, objectMapper),
              predicateFactory,
              filterTranslator,
              properties.isApplyRegexMaxLength())
          .withQuerydslAcceptance(acceptance.getIfAvailable(JsonbQuerydslAcceptance::none));
    }

    private static ValueConverter valueConverterOrDefault(
        ObjectProvider<ValueConverter> valueConverter, ObjectProvider<ObjectMapper> objectMapper) {
      return valueConverter.getIfAvailable(
          () ->
              new ValueConverter(
                  new DefaultFormattingConversionService(),
                  new JacksonEnumTextReader(objectMapper.getIfAvailable())));
    }

    @Bean
    @ConditionalOnMissingBean
    Tmf630JsonbClauseArgumentResolver tmf630JsonbClauseArgumentResolver(
        Tmf630JsonbClauseBuilder clauseBuilder) {
      return new Tmf630JsonbClauseArgumentResolver(clauseBuilder);
    }

    /** Lets the sort-key validator treat {@code @Tmf630JsonbFilter(root)} as a filter root. */
    @Bean
    @ConditionalOnMissingBean(name = "tmf630JsonbFilterRootLocator")
    Tmf630FilterRootLocator tmf630JsonbFilterRootLocator() {
      return new JsonbFilterRootLocator();
    }

    @Bean
    WebMvcConfigurer tmf630JsonbUrlBindingWebMvcConfigurer(
        Tmf630JsonbClauseArgumentResolver resolver) {
      return new WebMvcConfigurer() {
        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
          resolvers.add(resolver);
        }
      };
    }
  }

  /**
   * Resolves the Jackson 3 ({@code tools.jackson}) mapper the executors serialize payloads
   * with, failing the boot with an actionable message when none is defined. Spring Boot 4
   * auto-configures a {@code JsonMapper} bean (an {@link ObjectMapper} subtype) whenever
   * {@code spring-boot-jackson} is on the classpath, so most services get this for free.
   */
  private static ObjectMapper requireObjectMapper(ObjectProvider<ObjectMapper> provider) {
    ObjectMapper mapper = provider.getIfAvailable();
    if (mapper == null) {
      throw new Tmf630JsonbConfigurationException(
          "No tools.jackson.databind.ObjectMapper bean available — the tmf630-toolkit-jsonb "
              + "executors need one to (de)serialize JSONB payloads. Spring Boot 4 "
              + "auto-configures a JsonMapper out of the box (spring-boot-jackson); on "
              + "Spring Boot 3, add tools.jackson.core:jackson-databind and declare a "
              + "JsonMapper bean explicitly.");
    }
    return mapper;
  }
}
