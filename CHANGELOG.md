# Changelog

All notable changes to `tmf630-toolkit` are documented in this file.

## [3.7.0] - 2026-12-30

### Added: meters for the queries behind a list

- **A timer for the total-count query**, `opentmf.tmf630.total.count.query`, tagged `entity` and
  `outcome` (`success` / `error`). It covers the lists whose count the toolkit runs itself: the
  JPA and MongoDB correlated-sort executors, the JSONB filter executor and the child lists of both
  sub-resource controllers. A count that fails is timed too, and its exception goes on unchanged. A
  list read with `repository.findAll(predicate, pageable)` is not covered: Spring Data runs that
  count.
- **A counter of JSONB lists sorted on a path without a declared column**,
  `opentmf.tmf630.jsonb.undeclared.sorts`, tagged `entity`. Filters are not counted.
- **Nothing to switch on, nothing else changes.** The meters appear when the application has a
  `MeterRegistry` bean, each on its first event; without one nothing is registered. The statements
  sent to the database are the same with and without the meters. With several registries and no
  primary one nothing is recorded. Every tag value comes from the application's code, never from a
  request.
- **`Tmf630ListQueryListener`**, an interface an application may implement as a bean to receive the
  same events. What a listener throws is logged and never fails the list.
- The existing constructors stay. `Tmf630JpaCorrelatedSortExecutor`,
  `Tmf630MongoCorrelatedSortExecutor` and `Tmf630JsonbFilterExecutor` each gain one that takes the
  listeners. The two sub-resource base classes take them through a setter Spring calls, so a
  subclass does not change.
- README §18.

### Changed: dependencies and build

- Spring Boot 4.2.0 -> 4.2.1 (the imported BOM). With it, among others: Spring Framework 7.1.0 ->
  7.1.1, Spring Data JPA 4.2.0 -> 4.2.1, Spring Data MongoDB 5.2.0 -> 5.2.1, Hibernate 7.4.15 ->
  7.4.18, Jackson 3.1.8 -> 3.1.9, Micrometer 1.18.0 -> 1.18.1.
- Build only: the toolkit is built with Maven 3.10.2 or a later 3.10.x (was 3.9.x); applications are
  not affected. maven-surefire/failsafe 3.6.1 -> 3.7.0, maven-enforcer 3.7.0 -> 3.8.0, maven-source
  3.4.0 -> 3.5.0, build-helper 3.8.0 -> 3.9.0.

## [3.6.0] - 2026-11-24

### Fixed (JPA): case-insensitive filters no longer depend on the JVM's default locale

- **Fix.** Under a Turkish (or Azerbaijani) default locale, `eqi`, `nei`, `likei`, `containsi`,
  `startswithi` and `endswithi` on a JPA entity found nothing when the value held a capital
  `I`: `?status.eqi=ACTIVE ITEM` answered an empty list for a stored `ACTIVE ITEM`, and `nei`
  kept the row it should exclude. Querydsl's JPQL templates lower-case the value in Java with the
  default locale (`ITEM` became `ıtem`, a dotless `ı`) and compare it with the database's
  `lower(column)` (`item`). The toolkit now lower-cases the value itself with `Locale.ROOT`
  before handing it to Querydsl. The defect is in 3.5.2 and earlier releases.
- **Unchanged:** under every other default locale the JPQL text and its bound values are
  byte-identical to 3.5.2 (pinned for every locale the JVM ships, except Turkish, Azerbaijani and
  Lithuanian). `regexi` on JPA lowers both sides in the database and was not affected. Mongo
  (a case-insensitive regex) and JSONB (`LOWER(…) = LOWER(?)`, `ILIKE`) never lower-cased in
  Java and send the same queries as before.
- **Under Turkish only:** a value with a dotted capital `İ` is now lowered to `i̇` (`i` plus a
  combining dot), as under every other locale, where it was lowered to `i` before.
- The sort parser's message for a rich sort term outside its context names the kind as
  `simple-rich` under every locale (it read `sımple-rıch` under Turkish).

### Added (JSONB, opt-in per field): a payload field copied into a real column, `@Tmf630JsonbColumn`

- **Opt-in per field; nothing changes for an entity that declares nothing.** Ledgers #4250 and
  #4256; design note `docs/JSONB_DECLARED_COLUMN.md`.
- **The declaration.** A field of the `@Tmf630JsonbBacked` row entity annotated
  `@Tmf630JsonbColumn(path = "sendTime")` is a real column holding a copy of the payload's value at
  that domain path. The payload stays the complete document, and the response is read from it.
- **What uses the column:**
  - every URL value operator on that path is a typed column comparison (`sent_at >= ?`);
  - the sort orders by the column, and the count uses it.
  - An ordinary index serves them, and a table partitioned on the column is pruned. Measured at
    1,000,000 rows: a month's page drops from 759 ms to 0.2 ms, and the date-sorted page from
    2,862 ms to 0.3 ms.
- **What still reads the payload:**
  - `filter=`;
  - the null tests under the default `isnull-semantics: MISSING_ONLY` (a NULL column cannot tell
    an absent key from a JSON null); under `NULLISH` they use the column;
  - the string operators, on a column that is not text.
- **The answers are the released ones.** `DeclaredColumnParityIT` asks every operator and both
  sorts of every scalar kind, at the top level and nested, of a declared twin. It requires the
  same answers, except where the payload's strict cast failed with a 500 and the column answers.
- **Startup refuses** a path through a list, a non-scalar, an unknown path, a field of another
  type than the domain field's (an enum may be copied into a `String`), a primitive field, a
  path declared twice, and a column name that is not a plain SQL identifier.
- **New API:**
  - `@Tmf630JsonbColumn`;
  - `JsonbDeclaredColumn`;
  - `JsonbEntityMetadata.declaredColumns()` and `declaredColumn(path)`; the previous
    six-argument constructor is kept;
  - `JsonbSortBuilder.buildOrderByClause(sort, types, declaredColumnOf)`;
  - `Tmf630JsonbColumns.copy(domainObject, row[, mapper])`, which fills the declared fields before
    a JPA save, through the domain object's public accessors and the row's public setters;
  - the bean `Tmf630JsonbColumnCheck.mismatches(rowType)`, which lists the rows where a column and
    the payload differ.
- **Writing.** A hand-written update sets the payload and the column in one statement. A trigger
  cannot fill a partition key, and a generated column cannot be one (both measured).
- **Tests:** `Tmf630JsonbDeclaredColumnIT` (column use, one partition scanned, the null-test rule,
  the check), `DeclaredColumnParityIT`, and `JsonbDeclaredColumnTest`.

### Changed (JSONB): startup refuses a table name that is no table reference

- The module writes an entity's table name into its SQL as it is, as since 3.0 (`@Table(name)`,
  else the class name in snake case). Startup now checks that it is a table reference
  (`JsonbTableReferenceTest`, `JsonbEntityMetadataTest`).
- **Every form PostgreSQL accepts keeps working**, proven by a write and a filtered read on
  PostgreSQL (`Tmf630JsonbTableNameIT`):
  - a quoted mixed-case name (`"\"CommunicationMessage\""`), also with a space or a dot inside the
    quotes;
  - `$` or non-ASCII letters;
  - two or three dot-separated parts, each quoted or not;
  - whitespace at the two ends of the name, written into the SQL unchanged.
- **Refused, by name, at startup.** Each of these boots in 3.5.2 and is refused now on purpose,
  because the name is not ONE table reference:
  - whitespace inside the name, `;`, a comment marker (`--`, `/*`) or a parenthesis, outside double
    quotes (`message m` was read by a `SELECT` as a table with an alias, and refused by an
    `INSERT`);
  - text directly before an opening or after a closing double quote other than `.` (`m"x"`,
    `"message"m`: a table with an alias; PostgreSQL answers its `SELECT` and refuses its `INSERT`
    with a syntax error, `Tmf630JsonbTableNameIT`);
  - a comma outside double quotes (`message,other`, a join);
  - a double quote that is never closed (`"open`);
  - `?` outside double quotes, which the JDBC driver reads as a parameter.
- Still passing the check and failing at the first query, as in 3.5.2: backticks and names of four
  or more dot-separated parts.
- Not changed: `@Table(schema = …)` is still ignored; the connection's `search_path` decides the
  schema, or the name carries it.

### Added: URL filters on a field of an open JSON type (`Map`, `JsonNode`), on JSONB and Mongo

- **Additive.** Every request this changes answered the core's 400 before:
  `Field "j" has type JsonNode which cannot be converted from a String.` Ledger #4246, design note
  `docs/URL_FILTER_ON_FREE_JSON_VALUE.md`.
- **Which fields.** A field declared as a `Map`, or as a Jackson `JsonNode` (Jackson 3 or 2), at
  any position, an array element included. A TMF characteristic's `value` is the usual one. An
  `Object` field keeps its released behaviour.
- **What a value means.** The value is read as JSON, the same way on JSONB and on Mongo:
  - `characteristic.value=42` finds a stored number equal to 42 (`42`, `42.0`) and the string
    `"42"`;
  - `=true` finds the boolean and the string `"true"`;
  - any other value finds the string.
  - `in` and `nin` take every reading of every value.
  - An ordering (`gt`, `gte`, `lt`, `lte`, `between`) compares numbers only. A value that is not a
    JSON number answers 400 `Operator requires a number for the JSON-typed field: <field>`.
  - The string operators (`eqi`, `like`, `contains`, `startswith`, `endswith`, `regex` and their
    case-insensitive forms) match strings only.
- **`ne`, `nei` and `nin`** keep each backend's released reading (ledger #4247):
  - on JSONB, a value is present, is not null, and is none of the readings;
  - on Mongo, no value is one of the readings, and a document without the field matches too.
- **Mongo's `filter=`** on such a field reads its literal the same way. It too answered the
  converter's 400 before. JSONB's `filter=` is unchanged.
- **JSONB sends one SQL/JSON path per clause.**
  - Equality and `in` are sent as `payload @? ?::jsonpath`
    (`$."characteristic"."value" ? (@ == "42" || @ == 42)`), which a
    `GIN (payload jsonb_path_ops)` index serves.
  - Every other operator is sent as `jsonb_path_exists(payload, ?::jsonpath)`.
  - A split collection is answered in its child table.
- **JPA keeps the 400, with the same message.** A value bound against a JSON column cannot be
  compared: it was measured as a 500, so it is refused.
- **Left out on purpose.** Each would change a released 200, so each could only be an opt-in:
  - paths below a JSON field (`characteristic.value.amount`) stay unknown fields;
  - nothing changes for `Object`.
- **New API:**
  - `JsonTypedFields.isJsonTyped(Class)`;
  - `JsonTypedValue`;
  - `ValueConverter.convertFilterValue(String, Class, String)` and
    `ValueConverter.cannotConvertMessage(String, Class)`.
  - `ValueConverter.convert` is unchanged: it still refuses a `Map` or `JsonNode`.
- **Tests:**
  - `Tmf630JsonbJsonTypedFieldIT` (PostgreSQL) and `Tmf630MongoJsonTypedFieldIT` (Mongo) ask the
    same requests against the same stored values and assert the same rows.
  - Unit tests: `JsonTypedValueTest`, `JsonTypedPredicateTest`, `JsonbJsonTypedPredicatesTest`.

### Added (JSONB, opt-in, default unchanged): equality by containment, served by the GIN index

- **Opt-in; the default is unchanged.** `opentmf.tmf630.jsonb.equality=containment`; the default
  is `extraction`.
- **The default, `extraction`, is the 3.5.2 behaviour:**
  - `EQ` and `IN` compare the extracted text, cast by the field's declared type:
    `payload#>>'{receiver,postalAddress,city}' = ?`, `(payload->>'priority')::bigint = ?::bigint`.
  - An expression index on exactly that expression serves it, as the design (§2.2) tells adopters
    (`Tmf630JsonbIndexPlanDefaultsIT`).
  - A value stored in another JSON type is found through its text or cast, as before:
    `?s=42` finds a String field holding the number `42` (`Tmf630JsonbEqualityDefaultsIT`).
- **The opt-in, `containment`:**
  - On an object path (no collection on the way, no positional `[N]`), and for a String or
    CharSequence, an enum, an integer or decimal type, or a Boolean field:
    - `EQ` is `payload @> ?::jsonb`, with the value nested under the path:
      `{"receiver":{"postalAddress":{"city":"Berlin"}}}`;
    - `IN` is an `OR` of such fragments.
  - Through an array, `EQ` and `IN` become containment through the array (`{"tags":["x"]}`).
  - A GIN index on the payload serves them (`Tmf630JsonbIndexPlanIT`). An expression index made
    for equality no longer serves `?field=X`: create `GIN (payload jsonb_path_ops)`.
  - **Containment is type-exact, as on the Mongo backend** (`Tmf630JsonbEqualityParityIT` pins
    each case with both row sets):
    - a String field holding the number `42`, the boolean `true` or the number `42.0` is not
      found by `?s=42`, `?s=true` or `?s=42.0`;
    - an Integer field holding the string `"42"` or `" 42"` is not found by `?n=42`;
    - a BigDecimal field holding the string `"1.5"` is not found by `?d=1.5`;
    - a Boolean field holding `"true"`, `"yes"` or `1` is not found by `?b=true`.
  - A decimal compares by value (`1.5` finds `1.50`). Containment reads no row's text, so an
    unreadable value in an Integer field (`"abc"`, `42.0`) does not fail `?n=42`.
  - These keep the extraction even under the opt-in: the date-time types (they would compare
    text and miss `…+02:00` or `.000Z` forms of the same instant), every other type (`UUID`,
    `Object`, `Map`, …), a positional path, and `NE`, `NIN`, the ranges, the case-insensitive
    and the pattern operators.
- **New API:**
  - the enum `JsonbEqualityMode`;
  - the constructor `JsonbPredicateFactory(extractor, isnullSemantics, regexEnabled, mapper,
    equalityMode, castMode)`; the older constructors keep the defaults;
  - `buildOnObjectPath` / `buildMultiOnObjectPath`, which follow the factory's mode.

### Fixed (JSONB `filter=` and the GIN index)

- **Fix.** The same rows on every request that answered. A request that failed with a 500 now
  answers rows or a 400.
- **On a JSONB-backed entity, a GIN index on the payload can now serve `filter=`.** The
  translator emitted the function `jsonb_path_exists(payload, ?::jsonpath)`. PostgreSQL serves
  a `GIN (payload jsonb_path_ops)` (or `jsonb_ops`) index only through the operators `@>`, `@?`
  and `@@`, never through a function call. So every `filter=` query read the whole table,
  including on services that had created the index the design document recommends. The
  translator now emits the operator `payload @? ?::jsonpath`. The JDBC text reads
  `payload @?? ?::jsonpath`; the driver turns `??` into `?`. The same form now covers the root
  filter, `&&` and `||`, the split-collection `EXISTS` subquery and the `COUNT` query.
  - The index serves a filter when every `||` branch carries an equality; inside `&&`, one
    equality is enough. That covers `@.a == 'x'`, `@.a == 'x' || @.a == 'y'`,
    `@.a == 'x' && @.n > 5`, and an array correlation on an equality. The plan shows a Bitmap
    Index Scan.
  - The index has no key for a filter with no equality (ranges only, `!=`, `=~`, `!(...)`), nor
    for one where a `||` branch has none (`@.a == 'x' || @.n > 5`). Such a filter keeps the
    function form `jsonb_path_exists(payload, ?::jsonpath)`, and PostgreSQL scans the table, as
    before 3.6.0.
  - This matters under a generic plan. PostgreSQL switches a server-prepared statement to a
    generic plan after its first five executions, and such a plan cannot see the path. In the
    operator form it would always pick the index, read all of it and recheck every row. Measured
    under a generic plan on 20,000 rows (PostgreSQL 18.1, `Tmf630JsonbKeylessFilterGenericPlanIT`):
    - a keyless filter read 1,370 buffers in the operator form, and reads 1,112 in the function
      form, which is exactly the plain scan's 1,112;
    - a filter with an equality keeps its index scan, at 9 to 49 buffers.
  - The translator decides by reading the path it emits, by the rules PostgreSQL extracts index
    keys with, and errs one way only: a filter it is not sure about (a positional `[N]`, an item
    method such as `.type()`, a negation) keeps the function form.
  - Both forms return the same rows. No adopter action is needed: an existing GIN index starts
    being used for a filter with an equality, and nothing else changes.
- **What the operator answers differently.** The operator suppresses errors that the function
  raises. The path the toolkit emits is always the lax `$ ? (<filter>)`, and inside that filter
  both forms already treat an error as no match. Measured, with the same answer in both forms:
  - a missing key, a value of another type, arithmetic on text, division by zero;
  - an unparseable date-time, `.double()` on text, an out-of-range subscript.

  Both forms still raise an error for a date-time comparison that needs a time zone, for an
  undefined `$variable`, and for a jsonpath syntax error. The only difference is a body that
  closes the wrapper and goes on outside the filter, such as `$[?(@.a == 1) + (1)]` or
  `$[?(@.a == 1).double()]`. The function raised an error (HTTP 500). Such a body is now
  refused before any SQL runs (next entry), so no request gets the operator's silent empty
  page instead.
- **On JSONB, a `filter=` body that leaves its `$[?(...)]` wrapper is now a 400 (was a 500).**
  Outside string and regex literals, the body's parentheses must never close the wrapper early,
  and all of them must be closed at its end.
  - `$[?(@.status == 'NEW') || (@.status == 'DONE')]` balances by count, but its body closes
    the wrapper after the first comparison. On JSONB it was a jsonpath syntax error (500);
    the QueryDSL terminal already refused it with a 400.
  - `$[?(@.a == 1) + (1)]` and `$[?((@.a == 1)]` are refused the same way.
  - Parentheses inside string literals (`'a) || (b'`) and regex literals (`/^a\)/`) do not
    count.
  - Write a disjunction inside one wrapper: `$[?(@.status == 'NEW' || @.status == 'DONE')]`.
- **`filter=` array correlation now works on a JSONB-backed entity without split collections.**
  `$[?(@.characteristic[?(@.name == 'k3' && @.value == 'v10')])]` was translated to
  `$ ? (@.characteristic[*] ? (...))`. That is not a predicate in SQL/JSON path, so PostgreSQL
  rejected it with `syntax error at or near ")" of jsonpath input`. The request failed with an
  unhandled `BadSqlGrammarException` (HTTP 500, unless the service maps that exception). The
  defect has been there since 3.0.0. It affected every place an array filter stands as a
  predicate: alone, next to `&&` / `||` / `!`, and nested
  (`$[?(@.item[?(@.tag[?(@.code == 't7')])])]`).
  - Such a filter is now emitted as `exists(@.characteristic[*] ? (...))`, one `exists` per
    level. It matches within one array element, as on the other backends, and a GIN index on
    the payload serves it.
  - An array filter used as an operand, such as `@.items[?(@.state == 'Y')].id == 'i1'`, already
    worked and keeps its form.
  - Split collections were never affected: their decomposer strips the wrapper before
    translation.

### Fixed (JSONB filters on an enum field)

- **Fix.** A request that failed with a 500 now answers. `.eqi` / `.nei` on an enum stored by a
  wire value never matched; they now find it.
- **On JSONB, a filter on a field declared as an enum no longer fails.** The defect has been
  there since 3.0.0. `EQ`, `NE`, `IN`, `NIN`, the ranges and the `LIKE` family all bound the enum
  constant itself. The PostgreSQL driver refuses that ("Can't infer the SQL type to use for an
  instance of …"), so the request failed with an unhandled `BadSqlGrammarException` (HTTP 500).
  `.eqi` and `.nei` ran, but they bound `toString()`, and against an enum stored by a wire
  value they found nothing.
- **The value is now bound as the payload holds it:** the text that the service's
  `ObjectMapper` writes for that constant.
  - A `@JsonValue` or `@JsonProperty` wire value applies. A generated TMF enum with constant
    `IN_PROGRESS` and stored value `"inProgress"` is bound as `"inProgress"`.
  - Jackson 3 writes an enum with `toString()` by default (`EnumFeature.WRITE_ENUMS_USING_TO_STRING`),
    so an overridden `toString()` applies too.
  - The auto-configuration passes the context's mapper through the new constructor
    `JsonbPredicateFactory(extractor, isnullSemantics, regexEnabled, ObjectMapper)`. With the
    old constructor, or without a mapper bean, a default `JsonMapper` decides: it honours the
    annotations, not the service's own configuration.
- **What a URL can name** is covered by the next entry.

### Fixed (an enum filter value by its wire value, on every backend)

- **Additive, every backend (the one change to the core in 3.6.0).** A request that answered 400
  now answers. Nothing that answered changes: the new step runs only after the String factory
  and the constant name have both failed.
- **A URL can now name an enum by its wire value on JPA, Mongo and JSONB.** Two shapes of enum
  were affected: a `@JsonValue` enum without a public static `String` factory, and an enum with
  `@JsonProperty` on its constants. Both could be named only by the Java constant
  (`?state=IN_PROGRESS`). The value TMF documents and the payloads carry (`?state=inProgress`)
  was a 400 `Field "state" (…) could not be parsed`. A client that knows only the wire values
  could not filter on such a field.
- `ValueConverter` keeps its order and adds one last step before the 400:
  1. a public static `String` factory (an OpenAPI generator's `fromValue`);
  2. the constant name;
  3. **new:** the text as the service's `ObjectMapper` reads that enum (`@JsonValue`,
     `@JsonProperty`, and Jackson 3's read-by-`toString()` default).

  Every URL that worked keeps working. A text that is one constant's name and another
  constant's wire value still resolves by the name.
- The same holds for a `filter=` literal on JPA and Mongo: `filter=$[?(@.state == 'inProgress')]`
  was the same 400 and now answers. JSONB's `filter=` always compared the stored text.
- **The mapper's answer counts only when it is exact.** The constant it reads must write back
  as exactly the text. So a typo stays a 400 under a mapper with
  `READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE` (which would map it to the
  `@JsonEnumDefaultValue` constant) or `READ_UNKNOWN_ENUM_VALUES_AS_NULL`. Under a
  case-insensitive mapper, only the spelling the payloads carry is accepted.
- **New API:**
  - the SPI `EnumTextReader`, and its Jackson implementation `JacksonEnumTextReader`;
  - the constructor `ValueConverter(ConversionService, EnumTextReader)`; the old constructor
    keeps the previous behaviour.
- **Wiring:** the attribute-filtering auto-configuration (and the JSONB URL binding when it
  builds its own converter) passes the context's mapper, or a default `JsonMapper` when there is
  none. `jackson-databind` is an optional dependency of `tmf630-toolkit-attribute-filtering-core`
  and `-autoconfigure`; without Jackson on the classpath, the reader is simply absent.

### Added (JSONB, opt-in, default unchanged): a stored value no cast reads is no match

- **Opt-in; the default is unchanged.** `opentmf.tmf630.jsonb.cast-mode=lenient`; the default is
  `strict`. These are the property and the default the design (§6) gives.
- **The default, `strict`, is the 3.5.2 behaviour and the design's recommended "fail fast":**
  one stored value the cast cannot read fails every typed filter and sort on that field, outside
  arrays (at the top level and in nested objects). Inside an array or a split collection such an
  element is skipped (see "JSONB URL operators on a field inside an array"). Examples:
  `"someday"` in a LocalDate field, `"abc"` or `42.0` in an Integer field, `"maybe"` in a Boolean
  field. The error is, for instance, `invalid input syntax for type date`
  (`Tmf630JsonbUnreadableValueDefaultsIT`).
- **The opt-in, `lenient`:**
  - Every typed cast (numbers, booleans, dates, times) reads only text PostgreSQL's input function
    accepts: `CASE WHEN pg_input_is_valid(payload->>'ld', 'date') THEN (payload->>'ld')::date END`.
  - This holds in filters, plain sorts and correlated sorts. Such a value is no match, and sorts
    as a null (`Tmf630JsonbUnreadableValueIT`).
  - Text the cast reads is read as before: `"7"` in an Integer field is 7.
  - **It needs PostgreSQL 16 or later** (`pg_input_is_valid`). Below 16 the module refuses to
    start lenient with `tmf630-toolkit-jsonb with opentmf.tmf630.jsonb.cast-mode=lenient needs
    PostgreSQL 16 or later: …`. The `Tmf630JsonbPostgresVersionCheck` bean is created only
    under `lenient`.
  - `pg_input_is_valid` is not IMMUTABLE, so no expression index serves a lenient typed range,
    and an index on the plain cast does not serve the guarded expression.
- **PostgreSQL 15 stays supported under the defaults**, as the design (§10) states. No version
  check runs (`Tmf630JsonbPostgres15IT` runs the defaults on PostgreSQL 15, and shows that lenient
  refuses to start there).
- **New API:**
  - the enum `JsonbCastMode`;
  - `JsonbCast.read(text, mode)`, `readParenthesized(text, mode)` and `readRepeatsText(mode)`;
    `JsonbCast.read(text)` is the plain cast;
  - `JsonbSortBuilder(extractor, nullsLast, castMode)`;
  - the `JsonbPredicateFactory` constructor above.

### Fixed (JSONB `filter=` null tests, `in` and `nin`)

- **Fix.** A 500 now answers rows or a 400. `== null` and `!= null` now answer what the
  released README promised ("`!@.field` / `== null` matches only documents where the field is
  missing").
- **`filter=$[?(!@.field)]` now answers on JSONB.** It reached PostgreSQL as a jsonpath syntax
  error (HTTP 500) on every type and position. It is now the `isnull` test, as the README
  documents and the other backends do: `!(exists(@.field))`.
- **`@.field == null` and `@.field != null` now mean "no value" and "a value", as on the other
  backends.** Before, JSONB compared with a stored JSON `null`. So under the default
  `MISSING_ONLY`, `== null` found only rows storing an explicit `null`, and never the rows
  without the field, which the documented meaning (and Mongo's `$exists: false`) selects.
  - Now `!@.field` and `== null` are the field absent, and `!= null` is the field present (an
    explicit `null` is present).
  - Under `isnull-semantics: NULLISH`, a JSON `null` counts as no value too:
    `exists(@.field ? (@ != null))`.
  - The translator now takes the configured setting
    (`JsonbJsonPathTranslator(extractor, column, regexEnabled, IsnullSemantics)`).
- **The JsonPath library's operators that `filter=` does not support are now a 400 on JSONB (was
  a 500)**, with the core's message `Unsupported token in jsonPath filter near: …`.
  - The words: `in`, `nin`, `size`, `empty`, `contains`, `anyof`, `noneof`, `subsetof`, `all`,
    `exists`, `type`, `matches`, in any case (`IN` too).
  - The symbols: `===`, `!==`.
  - As the README states, they are not part of the `filter=` grammar on any backend; for a set
    of values use the attribute operators `.in` / `.nin`.
  - JSONB passed them to PostgreSQL, which answered with a jsonpath syntax error. The list is read
    from Jayway's operator enum (`com.jayway.jsonpath.internal.filter.RelationalOperator`), the
    library the core validates `filter=` with. It lives in Jayway's `internal` package: a Jayway
    upgrade that moves it fails the build on purpose, so the list can never silently drift.
  - A word inside a literal, as a field name (`@.size`), or followed by `(` (PostgreSQL's own
    `exists(…)`) is no operator and stays as it was.
- **A negated array match, `!@.arr[?(…)]`, is now a 400 on JSONB (was a 500)**, with the core's
  message `Negation of array-match expressions is not supported in jsonPath filter.`

### Fixed (JSONB URL operators on a field inside an array)

- **Fix.** These requests never matched (and `isnull` matched every row). They now answer for any
  element, as on Mongo.
- **On JSONB, a URL attribute operator on a field inside an array, or on a collection field,
  now answers for ANY element, as the Mongo and JPA backends and `filter=` already did.**
  Before, the toolkit emitted an extraction such as `payload#>>'{characteristic,name}' = ?`,
  which reads nothing through an array. Every value operator matched no row; `isnull` matched
  every row and `isnotnull` none. A field of a list of strings (`?tags=x`) compared the list's
  text and missed `["x","y"]`. This affected every operator on such a path, on every type, since
  3.0.0. TMF resources are full of such arrays (`characteristic`, `relatedParty`, items).
- **Under the default `cast-mode=strict`, an element no cast reads is skipped inside an array or
  a split collection**, so such a request answers instead of failing: 3.5.2 answered every such
  request (with no row), and an upgrade must not turn that answer into a 500.
  - Only a value in its type's JSON or ISO-8601 form is read there: `5`, `-1.5e3`, `true`,
    `2025-01-01`, `08:00:00`, `2025-01-01T08:00:00`, `2025-01-01T08:00:00Z` or `+02:00`.
  - Other forms the cast would also read are skipped there too: `20250101`, `yes`, `t`, `1` (as a
    boolean), `+7`, `.5`, `NaN`, `24:00:00`, `2025-1-1`, a lower-case `z`.
  - Outside arrays (the top level and nested objects) strict fails as before;
    `cast-mode=lenient` skips everywhere, by PostgreSQL's own input check.
  - The test needs nothing beyond PostgreSQL 15 and never raises: measured on 15 and 18 for
    every typed cast (`Tmf630JsonbUnreadableElementIT`, `Tmf630JsonbPostgres15IT`; the design
    note §6 has the table).
- **What the toolkit emits now:**
  - Every operator, `EQ` and `IN` included under the default `equality=extraction`: one
    `EXISTS (SELECT 1 FROM jsonb_array_elements(…) AS e1 WHERE …)` per array step, with the
    operator's usual form on the element. A value stored where an array is declared (an object,
    a scalar) holds no element, and raises no error.
  - Under `equality=containment` (the opt-in above), `EQ` and `IN` on a type with a containment
    fragment are containment through the array instead:
    `payload @> '{"characteristic":[{"name":"x"}]}'` (and `{"tags":["x"]}`, or
    `{"item":[{"tag":[{"code":"x"}]}]}` for an array inside an array). The GIN index on the
    payload serves it.
  - `isnotnull`: some element holds the field. `isnull`: no element does.
  - A path into a split collection (`?items.state=PENDING`) is answered in the child table, as
    `filter=` already was: `EXISTS (SELECT 1 FROM <child> WHERE parent_id = <parent>.id AND …)`.
    Before, it read the parent payload, which no longer holds the items.
  - A positional path (`?items[0].state=X`) keeps the extraction.

### Fixed (JSONB `contains`, `startswith` and `endswith` match their value literally)

- **Fix.** The released design promised it ("Escape `%` / `_` from the value at
  parameter-binding time"), and the Mongo and JPA terminals have always matched literally.
- **On JSONB, `%` and `_` in the value of `contains`, `startswith`, `endswith` and their `i`
  forms are no longer wildcards.** Since 3.0.0, `?name.contains=50%` also found "500 off" and
  `?code.startswith=a_` found "abc". The QueryDSL terminal (JPA and Mongo) matches them
  literally.
- **Now the value is bound with `%`, `_` and `!` escaped by `!`, under an explicit
  `ESCAPE '!'`**, the escaping the QueryDSL terminal uses:
  `payload->>'name' LIKE '%' || ? || '%' ESCAPE '!'`. The same holds on every position (nested,
  inside an array, in a split collection).
- `like` and `likei` are unchanged: their value is the pattern.

### Fixed (JSONB: a backslash in a `contains` value is a plain character)

- **Fix**, the consequence of the literal matching above. It is listed on its own because a
  caller may have relied on the old reading.
- **On JSONB, a backslash in the value of `contains`, `startswith`, `endswith` or an `i` form now
  matches a backslash.** Before, it was PostgreSQL's implicit LIKE escape: `?note.contains=50\%`
  found "50%", and `?code.contains=x\y` found "xy".
- A caller who escaped a `%` or `_` by hand with a backslash now gets no match for it. Send the
  value as it is (`?note.contains=50%`), which now matches literally.
- This is how the QueryDSL terminal has always read a backslash. `like` / `likei` patterns keep
  PostgreSQL's backslash escape.

### Fixed (JSONB `filter=` forms PostgreSQL cannot parse are a 400, not a 500)

- **Fix.** These reached PostgreSQL as a jsonpath syntax error (HTTP 500, measured on 18.6). The
  released README lists them under "What `filter=` does NOT support (rejected with 400)". They are
  now the core's 400, before any SQL:
  - a bare exists test, `$[?(@.field)]` (also inside an array match): "Expected comparison
    operator in jsonPath filter.";
  - recursive descent, `$[?(@..field == 'x')]`: "Unknown field path: .field" (the core's message
    under `on-unknown-json-path-field: REJECT`);
  - a function PostgreSQL's jsonpath does not have (`count()`, `min()`, `max()`, `avg()`, …):
    "Expected comparison operator in jsonPath filter.";
  - `length()` compared by anything but `==`: "length() supports only == comparison; use [?(...)]
    for non-empty checks."
- **PostgreSQL's own jsonpath that answers stays accepted on JSONB**, an extension the Mongo and
  JPA terminals refuse with 400: `exists(…)`, the item methods (`.type()`, `.size()`, `.double()`,
  `.datetime()`, `.keyvalue()`, …), `like_regex`, `starts with`, arithmetic, `$` references, and
  a negated group `!(…)` (`Tmf630JsonbFilterDefaultRefusalsIT`).

### Added (JSONB, opt-in, default unchanged): refuse what the QueryDSL terminal refuses

- **Opt-in; the default is unchanged.** `opentmf.tmf630.jsonb.querydsl-acceptance=true`. The
  default, `false`, is the 3.5.2 behaviour: JSONB answers requests that JPA and Mongo refuse,
  because it never asks the field's declared type (`Tmf630JsonbTypeGateDefaultOffIT`). A service
  that does nothing sees no change.
- Under the opt-in, JSONB puts every request to the core's own builders before it emits any SQL
  and discards what they build. A request they refuse is the core's 400 with the core's message,
  and not one statement reaches the database (`Tmf630JsonbTypeGateIT`,
  `Tmf630JsonbGateBeforeDatabaseIT`). Refused under it:
  - a string operator (`eqi`, `nei`, `contains`, `startswith`, `endswith`, `like` and their
    case-insensitive forms) or `.regex` / `.regexi` on a number, date, boolean or enum field,
    also inside an array;
  - in `filter=`: `=~` on a non-string; a literal the declared type cannot read
    (`@.quantity == 'abc'`); an ordered comparison with `null` (`@.quantity > null`);
  - the regex cap, `opentmf.tmf630.attribute-filtering.regex.max-length`, on the URL and in
    `filter=`;
  - PostgreSQL-only jsonpath in `filter=`: `exists(…)`, the item methods, `like_regex`,
    `starts with`, arithmetic and `$` references.
- **A field of an open JSON type counts as any type.** `Object`, `Map` and `JsonNode` fields are
  never refused for their type, at or below the field, so a search on a TMF characteristic's
  `value` does not turn into a 400. The QueryDSL terminal refuses an ordering on an `Object`
  field; JSONB under the opt-in does not.
- Unchanged under the opt-in too: a negated group `!(…)` in `filter=` passes, with the comparisons
  inside it checked; an unknown field inside `filter=` narrows to no rows and is never dropped.
- **Core, additive:** `JsonPathFilterPredicateBuilder.elementMatch(collection, inner)`, a protected
  hook for how an accepted array match is represented on a root that is not a JPA entity. The
  default is Mongo's `ELEM_MATCH`, exactly as before, including the 400 when querydsl-mongodb is
  absent (`JsonPathFilterPredicateBuilderElementMatchTest`).

### Added (JSONB, opt-in, default unchanged): the regex length cap

- **Opt-in; the default is unchanged.** `opentmf.tmf630.jsonb.apply-regex-max-length=true`. The
  default, `false`, is the 3.5.2 behaviour: JSONB applies no length cap to a regex pattern.
- The released README bounds the regex operators by
  `opentmf.tmf630.attribute-filtering.regex.max-length` (default 256), and the Mongo and JPA
  terminals apply it. Under the opt-in, `.regex` / `.regexi` and `=~` with a longer pattern are
  the core's 400 on JSONB too: `Regex pattern too long for field: name`
  (`Tmf630JsonbRegexCapOptInIT`).
- **Why turn it on:** the pattern runs on the database. A service that accepts regex from its
  callers should bound it as the other backends do.

### Documentation

- README: under `on-unknown-json-path-field: IGNORE` (the default), the Mongo and JPA terminals
  DROP an unknown field's comparison. The request answers as if that part of the filter were not
  there, so a mistyped field returns every row. The README had promised "an empty result"; it now
  says what the code does and advises `REJECT`. The code is unchanged. JSONB answers an unknown
  field with no match.
- README: what `ne` / `nin` / `!=` mean on each backend, through an array and on a missing or null
  value; the backends differ, and the table says how.
- README: JSONB's `filter=` accepts PostgreSQL's own jsonpath (above).
- Design: §5 (equality), §6 (the cast mode) and §10 (PostgreSQL 15, 16 for lenient).
- README: "Indexes for a JSONB-backed entity". It says which query forms a
  `GIN (payload jsonb_path_ops)` index serves and which an expression index on the exact
  expression serves, what each costs, and how to check a deployment. Measured on PostgreSQL 18.1
  and pinned by `Tmf630JsonbExpressionIndexGuideIT`.
  - **A date or time field cannot have an expression index.** PostgreSQL refuses an index on
    the toolkit's text casts to `date`, `time`, `timestamp` and `timestamptz`, because they are
    not immutable. A range or a sort on such a field scans the table, as in every 3.x release.
  - The design's §2.2 had recommended exactly such an index
    (`((payload->>'creationDate')::timestamptz)`), which PostgreSQL refuses. §2.1, §2.2 and §5
    are corrected to what the code emits.
- README: the JSONB combination suite, with its size and run time.
- README: "What `ne`, `nin` and `!=` mean on each backend" now states that each backend keeps its
  released meaning, by decision (ledger #4247): there is no unification and no setting.
- README: "A value of another JSON type: lenient on JSONB, by intention" (ledger #4246). JSONB
  reads a value stored in another JSON type than the field declares, by its text or cast, as in
  3.5.2, and this is now documented as intended rather than left unexplained. The section gives
  measured examples, says that type-exact equality is the opt-in `equality=containment`, and
  says that Mongo compares type-exactly, as released. It also notes that `cast-mode=lenient`
  avoids the 500 that the default `strict` answers on an `Integer` field holding `5.0`.

### Build (contributors)

- **Snapshot normalization is off for every build of this repository.** `.mvn/maven.config`
  carries `-Daether.artifactResolver.snapshotNormalization=false`, and the enforcer stops a
  build at `validate` when the line is missing or overridden. A resolved timestamped snapshot no
  longer overwrites the shared `-SNAPSHOT.jar` base file that another build on the machine may be
  using. The published jars are unchanged.
- **The compatibility report installs the candidate into a private local repository.**
  `tmf630-toolkit-compat/run.sh` installs the working tree into `target/compat-m2` (or
  `COMPAT_LOCAL_REPO`) and never into the shared `~/.m2/repository`, which serves as its
  read-only tail.

### Dependencies

- Spring Boot 4.1.2 -> 4.2.0 (the imported BOM). With it, among others: Spring Framework 7.0.10 ->
  7.1.0, Spring Data JPA 4.1.2 -> 4.2.0, Spring Data MongoDB 5.1.2 -> 5.2.0, the MongoDB driver
  5.8.1 -> 5.13.0, Jackson 3.1.7 -> 3.1.8, Micrometer 1.17.2 -> 1.18.0.
- Applications on Spring Boot 4.1.x keep working: the whole test suite passes with
  `-Dspring-boot.version=4.1.2` as well. The README's requirements now read "4.1.x and 4.2.x".
- Build only: sonar-maven-plugin 5.8.0.7211 -> 5.9.0.7382.

## [3.5.2] - 2026-11-04

### Fixed

- **No more `BeanPostProcessorChecker` warning at startup.** `Tmf630AttributeFilteringAutoConfiguration`
  declared its resolver-ordering `BeanPostProcessor` through a non-static `@Bean` method, so Spring
  created the auto-configuration while it was still registering post-processors, and every
  application logged that the bean "is not eligible for getting processed by all
  BeanPostProcessors". The method `tmf630ResolverOrderingPostProcessor` is now `static`. Behaviour
  is unchanged. Code that called it on an instance must now call it on the class.

### Changed

- Spring Boot 4.1.2 (was 4.1.1); maven-surefire/failsafe 3.6.1, jacoco 0.8.16, maven-enforcer
  3.7.0, central-publishing 0.12.0.

## [3.5.1] - 2026-10-13

### Fixed (TMF-630 lists let Spring's `page`/`size` pass under `WARN`/`REJECT`)

- **A TMF-630 list now refuses (or, under `WARN`, reports) Spring's bare `page` and `size`.**
  The 3.5.0 guard left every list handler unjudged, because a filter terminal owns its
  query string through the filter grammar. But `Tmf630FilterParser` skips `page` and `size`
  as reserved names, so `?page=0&size=10` reached the paging resolver unjudged on exactly
  the routes callers page the most. A `TmfRichPageable` list ignores both and serves its
  default limit; a plain-`Pageable` list reads them through Spring's fallback, a grammar
  the TMF-630 contract does not declare. This was found by the template's gate against
  3.5.0 (`GET /sampleRecord?page=0&size=10` → `200`).
- The refusal on a list names how the list pages:
  `unknown query parameters 'page', 'size' — GET /sampleRecord is a TMF-630 list, which pages with offset and limit`.
  It is the same `TmfUndeclaredQueryParameterException` (`isListRoute()` is `true`),
  rendered by the same handler and counted under the same tags.
- **What stays untouched:**
  - `page.eq=2` / `size.eq=M`: the reserved check is exact-key, so a field named `size` is
    still filterable with an explicit operator;
  - a list that binds the name itself (`@RequestParam("size")`, `@Tmf630PassThrough`,
    `@Tmf630AcceptsQueryParameters`, a classifier);
  - a list with an argument the guard cannot see into, unless it names its vocabulary;
  - every handler open for another reason: catch-all maps, such as the integration
    adapters' pass-throughs, and `@Tmf630AcceptsAnyQueryParameter`.
- Additions, binary-compatible with 3.5.0: `Tmf630DeclaredQueryParameters.listRefusals(HandlerMethod)`
  and `SPRING_PAGING`; `TmfUndeclaredQueryParameterException.onList(...)`,
  `describeOnList(...)` and `isListRoute()`. `declaredBy` / `of` still answer empty for a
  list.
- Pinned by the ported catalog/journal cases (`Tmf630UndeclaredQueryParameterInterceptorTest`,
  which now asserts the list case), `Tmf630DeclaredQueryParametersTest$ListRefusals`, a
  real QueryDSL list in `Tmf630UndeclaredQueryParamsFilteringIT`, and the
  `@Tmf630PassThrough` / jsonb class-name pins.

### Adopter notes

- **`IGNORE` (the default) is still a no-op**, so the bump changes nothing for a service
  that has not switched the guard on.
- **A service on `WARN` or `REJECT`:** list callers sending `page`/`size` now show up in the
  `WARN` log and counter, or get a `400` under `REJECT`. They must page with
  `offset`/`limit`. If a list legitimately takes a name `size` (a real query parameter, not
  paging), bind it on the handler, and the guard keeps it.
- The plain-`Pageable` resolver's `page`/`size` fallback remains a Spring leftover that a
  later major stops reading.

## [3.5.0] - 2026-10-13

### Added (undeclared query-parameter guard — opt-in)

- **`Tmf630UndeclaredQueryParameterInterceptor` judges every read against what its
  handler declares.** Spring MVC silently ignores a query parameter no argument binds. On
  a hand-written read that turns a typo into a confident wrong answer: `?variantKey=winback`
  served the default variant (dnms-catalog, 2026-10-11), and `?rendtion=customer` served
  the masked rendition (dnms-journal, 2026-08-26). The filter grammar already refused
  unknown names on lists; this covers every other handler. It is switched by
  `opentmf.tmf630.undeclared-query-params.on-undeclared`:
  - `IGNORE` is the default and registers nothing.
  - `WARN` serves the request, logs the names and counts them.
  - `REJECT` answers `400` before any argument resolver or the handler runs.

  Only `GET`/`HEAD` on Spring MVC `HandlerMethod`s are judged, and the interceptor is
  ordered after the query-limits guard. Handbook [§17](README.md#17-undeclared-query-parameters-350).
- **The declared set is read off the handler signature and cached per handler.** It
  contains:
  - every `@RequestParam` (`name`/`value`/compiled name), and a non-annotated
    simple-typed argument (Spring's default binding);
  - `offset`, `limit` and `sort` for a `Pageable`/`TmfRichPageable`;
  - `sort` for a `Sort`/`TmfSort`;
  - `version` for a `TmfVersionedId`;
  - `fields` wherever `@Tmf630Response` runs (method or type, implementation or API
    interface);
  - the names of `@Tmf630PassThrough` and of the new `@Tmf630AcceptsQueryParameters`.

  Path variables, headers, body, cookies, request/session attributes, the principal, the
  response, `Locale` and similar arguments read nothing from the query.
- **Some handlers are left unjudged (open).** These are:
  - TMF-630 lists: `Predicate`, `@QuerydslPredicate`, `JsonbClause`,
    `@Tmf630JsonbFilter`. They are matched by class name, so core pulls in neither
    QueryDSL nor the jsonb module.
  - Handlers with an argument the guard cannot see into: a catch-all
    `@RequestParam Map`/`MultiValueMap`, the raw request, a model attribute, or an
    unrecognised type. Such a handler is judged again once it names its vocabulary
    with `@Tmf630AcceptsQueryParameters({...})`.
  - Handlers annotated `@Tmf630AcceptsAnyQueryParameter`, for external callers such as
    a gateway callback.

  Arguments filled by an application resolver are made known through
  `opentmf.tmf630.undeclared-query-params.non-query-arguments` (types or annotations
  that read no query name) or a `Tmf630QueryArgumentClassifier` bean (what they do read).
- **The refusal is `TmfUndeclaredQueryParameterException`, a
  `ServletRequestBindingException`.** Its message, which is also its problem detail,
  names the parameter(s), the route pattern and the declared set:
  `unknown query parameter 'variantKey' — GET /templates/content takes only docId, lang, variant`.
  `Tmf630UndeclaredQueryParameterExceptionHandler` renders it in the TMF-630 error shape
  (`"reason": "Unknown query parameter."`). Set
  `opentmf.tmf630.undeclared-query-params.exception-handler.enabled: false` to leave it to
  the service's own `ProblemDetail` rendering.
- **`WARN` logs and counts.** Each warned request logs one line at `WARN`, with control
  characters neutralised. With a `MeterRegistry` present, the counter
  `opentmf.tmf630.undeclared.query.params` is incremented, tagged `method`, `uri` and
  `outcome`. Parameter names are never tags. `Tmf630UndeclaredQueryParameterListener`
  beans receive every warned or refused request.
- **Public API for contract tests.** `Tmf630DeclaredQueryParameters.of(HandlerMethod)` →
  `Optional<Set<String>>` (empty = open), and `Tmf630QueryParameterContract`, which walks
  the application's `RequestMappingHandlerMapping` and compares every judged GET route
  with its OAS operation's `in: query` parameters. Path-item-level parameters are
  included and local `$ref`s are resolved. It reports the drift and the open routes.
  `Tmf630ResponseBodyAdvice.appliesTo(MethodParameter)` is now public, so the guard
  declares `fields` exactly where the projection runs.
- The behaviour is pinned by the cases of the two in-house precedents this replaces,
  ported: dnms-catalog's `UndeclaredQueryParameterGuard` (CAT-UNKNOWN-QUERY-PARAM-400-1)
  and dnms-journal's `UnknownQueryParameterConfiguration`. Where the two differed, the
  rulings below apply. The tests are `Tmf630UndeclaredQueryParameterInterceptorTest`,
  `Tmf630DeclaredQueryParametersTest`, `Tmf630QueryParameterContractTest`,
  `Tmf630UndeclaredQueryParamsIT`, `Tmf630UndeclaredQueryParamsFilteringIT`, and the
  pass-through / jsonb class-name pins in their own modules.
- New optional dependencies: `org.yaml:snakeyaml` in core (only for
  `Tmf630QueryParameterContract.readYaml`) and `io.micrometer:micrometer-core` in the
  autoconfigure module (only for the counter). Both are BOM-managed.

### Rulings (decided 2026-10-13)

- **`fields` is declared wherever the `@Tmf630Response` projection runs, and only there.**
  The contract-parity check requires the OAS to declare it there. The OAS gets fixed; the
  guard is not relaxed.
- **A `Pageable` declares what the paging resolvers read: `offset`, `limit`, `sort`.** The
  OAS declares `sort` where it is accepted. Spring's `page`/`size` are not declared and
  `REJECT` refuses them. The plain-`Pageable` resolver still honours them as a fallback
  in 3.5.0, but that fallback is a Spring leftover, and a later major stops reading them.
- **The refusal is a `ServletRequestBindingException`, so each service's ProblemDetail
  handler can render it.** The toolkit's own handler can be switched off.
- **No global allow-list.** Exemptions are per handler (`@Tmf630AcceptsQueryParameters`,
  `@Tmf630AcceptsAnyQueryParameter`, `@Tmf630PassThrough`), for the reason
  `@Tmf630PassThrough` has no global form.

### Adopter notes

- **The bump changes no request.** `on-undeclared` defaults to `IGNORE`, which registers
  no interceptor and no exception handler. The only new bean is
  `Tmf630DeclaredQueryParameters`, which the contract helper reads.
- **Switch it on per service: `WARN` for one release, then `REJECT`.** `WARN` is the caller
  audit: the log and the counter show by route every caller still sending a name the route
  does not take. Annotate the legitimate exceptions (pass-through vocabularies, external
  callbacks), then flip to `REJECT`. `REJECT` as the default is a later major.
- **Under `REJECT`, run the contract parity.** Every judged read's declared set must equal
  its OAS operation's query parameters. In practice the OAS must declare `fields` on every
  `@Tmf630Response` read and `sort` on every `Pageable` read that does not yet document
  them.
- **Services that render ProblemDetail** set `exception-handler.enabled: false`.
- **Services with their own argument resolvers** list the non-query ones under
  `non-query-arguments` (dnms-catalog: `OptionalJsonBody`). Otherwise those handlers stay
  open, and the contract helper's `openRoutes()` lists them.
- **Replacing the in-house guards.** dnms-catalog deletes `UndeclaredQueryParameterGuard`;
  note that `sort` is now accepted on its `Pageable` reads, which the OAS must document.
  dnms-journal deletes `UnknownQueryParameterConfiguration` and moves its
  `@ForwardedQueryParameters` lists to `@Tmf630AcceptsQueryParameters`. Journal's "always
  allowed" `offset`/`limit`/`fields`/`sort` no longer exist. Each name is accepted only
  where a handler reads it, so a catch-all's vocabulary must list e.g. `limit` itself.

## [3.4.0] - 2026-09-24

### Changed (regex on JPA roots renders the LIKE-expressible subset, rejects the rest)

- **`.regex` / `.regexi` / Part 6 `=~` now work on `@Entity` roots for the subset SQL
  `LIKE` can express, with the same rows as Mongo and JSONB.** A new translator in
  `PredicateFactory` renders the pattern itself instead of handing it to querydsl-jpa's
  `regexToLike`: literal characters (with `%`, `_` and the escape character escaped so
  they match themselves), `\`-escaped metacharacters, `.` → `_`, `.*` and `.*?` → `%`, a
  leading `^` and a trailing `$` as anchors, and the `i` flag as
  `lower(column) LIKE lower(pattern)`. An unanchored side is padded with `%`, so
  `name.regex=p` means *contains* `p` and `$[?(@.name =~ /^p$/)]` means *equals* `p`,
  exactly as the regex does. Anything outside the subset (`+`, `?` other than in `.*?`,
  `*` not after `.`, `[ ]`, `( )`, `{ }`, `|`, `\d`/`\w`/`\s`/back-references, `^`/`$`
  away from the ends) is a `400` whose message names the supported subset and the JSONB /
  Mongo escape. All three grammars are covered at once — attribute-side
  `.regex`/`.regexi`, the Part 1 `%3D~` encoded form and the Part 6 `=~` literal share
  the same factory path. Pinned by a three-backend battery over one seed:
  `Tmf630PredicateSqlJpaRegexParityIT` (JPA), `Tmf630PredicateMongoRegexParityIT`
  (Mongo) and `Tmf630JsonbUrlBindingParityIT#regexParityCases` (JPA + JSONB in one
  context) assert identical id sets for every in-subset pattern, and the documented
  remaining divergence — out-of-subset patterns are `400` on JPA and real regex on Mongo /
  JSONB — in its own test. Motivation: dnms-config-ui needs one paged request for
  *"id OR name OR legacyDocumentType contains term, case-insensitively"* against a
  relational catalog, which only the Part 6 grammar can express and which had no
  contains-capable operator on JPA.
- **`opentmf.tmf630.attribute-filtering.regex.allow-jpa-like-semantics` is inert and
  deprecated for removal.** Kept so existing configuration still binds (the record
  component on `Tmf630FilterSettings` and the property remain), it no longer changes
  behaviour; setting it logs one warning asking for it to be removed. It is not removed
  outright in this minor because dropping the `Tmf630FilterSettings` component and the
  `PredicateFactory` constructor parameter would break source compatibility for callers
  that construct either by hand; removal is a 4.0.0 item.
- **Adopter note: the bump itself changes nothing for a service that has not enabled
  regex.** `opentmf.tmf630.attribute-filtering.regex.enabled` still defaults to `false`,
  and that gate runs first on every backend, so a test pinning `.regex` → `400 "Regex
  operator is disabled."` (every dnms service today, e.g. dnms-catalog's
  `AuthoringFilterIT` and dnms-journal's `FilterOperatorGrammarIT`) stays green. The new
  behaviour appears only once a service sets `regex.enabled: true`; from then on `.regex`
  on a JPA root answers `200` with the LIKE-subset rows, or `400` naming the subset for an
  out-of-subset pattern, and any test that pinned the pre-3.4.0 JPA refusal is re-pinned
  in the same change that enables the operator. Nothing else gates the translator:
  `allow-jpa-like-semantics` is not required and only logs a warning if set.

### Fixed (JSONB `filter=` with `=~` was a `500`)

- **`=~` inside a JSONB `filter=` now lowers to Postgres `like_regex`.** The README has
  promised `=~ /pattern/i` on the JSONB backend since 3.0.0, but `JsonbJsonPathTranslator`
  passed the operator through verbatim into the SQL/JSON path, Postgres rejected it
  (`syntax error at or near "=" of jsonpath input`) and the caller received a
  `BadSqlGrammarException` as a `500`. The translator now emits
  `@.field like_regex "pattern"` (plus `flag "i"`), which Postgres evaluates with the
  same POSIX engine as the `~` operator behind the attribute-side `.regex`, so both grammars
  return the same rows; it is gated by `regex.enabled` and accepts only the `i` flag, exactly
  like the core builder. `JsonbJsonPathTranslator` gained a third constructor argument
  (`regexEnabled`); the two-argument constructor keeps regex disabled.

### Fixed (`tmf630-toolkit-attribute-filtering-autoconfigure` shipped no configuration metadata)

- **`spring-configuration-metadata.json` is generated again for the attribute-filtering
  starter.** The module compiles with an explicit annotation-processor path and
  `-processor` list for querydsl's Q-class generation, which replaces javac's classpath
  discovery, so Boot's `ConfigurationMetadataAnnotationProcessor` never ran and no release
  up to 3.3.0 carried metadata for the 20 `opentmf.tmf630.attribute-filtering.*`
  properties (no IDE completion, no deprecation hints). The processor is now on that path
  and in that list; the metadata marks `regex.allow-jpa-like-semantics` as deprecated
  since 3.4.0 with the reason above.

### Fixed (`500` on `^`, `[...]` and `\d` regex patterns under the compat flag)

- **Regex patterns that querydsl could not convert no longer surface as an unmapped
  exception.** With `allow-jpa-like-semantics=true` (3.0.0 – 3.3.0), a pattern containing
  `^`, `[`, `]` or a class escape such as `\d` reached querydsl-jpa's `regexToLike` at
  JPQL serialization, inside the repository call and past the argument resolver, where it
  threw `QueryException: '…' can't be converted to like form`. The toolkit's exception
  handler maps only `TmfFilteringException`, so the caller received whatever the
  application's catch-all produced — a `500` by default. Every such pattern is now
  rejected at parse time with a `TmfFilteringException` (`400`). In the same window
  `%` and `_` typed by the caller passed through `regexToLike` uninterpreted and acted as
  SQL wildcards (`/%p%/i` matched *contains p* on JPA and *nothing* on Mongo / JSONB,
  where it is a real regex over literal percent signs); they are now escaped and match
  literally on every backend.

## [3.3.0] - 2026-09-17

### Fixed (`500` with an empty body on any paged endpoint given one long query parameter)

- **A long query parameter no longer takes down the response.** The pagination `Link`
  header echoed the request's full query string in each of its four links, so
  `GET /x?fields=<≥2100 chars>&offset=10&limit=10` produced a header larger than
  Tomcat's 8 KB response-header buffer; Tomcat failed the commit, the application's
  catch-all `@ExceptionHandler` wrote into the same oversized header set and failed
  identically, and the client saw `500`, `Connection: close` and the body `0` (found by
  the DAST-2 active scan of 2026-09-17 on two adopters; every adopter with a paged list
  endpoint was exposed). Three independent layers now close it — see
  `docs/LINK_HEADER_BOUNDS_PLAN.md` for the measurements.

### Added (bounded `Link` header)

- **The `Link` header has a size budget.** When any single query-parameter value is
  longer than `opentmf.tmf630.paging.link.max-param-value-length` (default `256`), or
  the assembled header would be longer than `opentmf.tmf630.paging.link.max-length`
  (default `2048`), the header is **omitted**; `X-Total-Count`, `X-Result-Count`,
  `Content-Range` and the status are unchanged. A value is never dropped or truncated
  inside a link, because a `next` that drops a filter walks a different result set.
  Clients must treat `Link` as the SHOULD it is in TMF-630 Part 1 §4.5.1 and page by
  `offset`/`limit` against `X-Total-Count` when it is absent. New
  `Tmf630LinkHeaderSettings` record and a `Tmf630Util.applyLinkHeader(...)` overload
  taking it; the existing overload and `tmfPage(...)` use the defaults.

### Added (query-parameter guard — `opentmf.tmf630.query-limits.*`)

- **Oversize query parameters are rejected before any handler runs.** A new
  `Tmf630QueryLimitsInterceptor`, registered on every mapping by
  `Tmf630QueryLimitsAutoConfiguration`, measures the raw query string: a single value
  longer than `max-param-value-length` (default `2048`) answers `400`, a query string
  longer than `max-query-string-length` (default `4096`) answers `414 URI Too Long`,
  both as TMF `ErrorMessage` bodies via the new `Tmf630QueryLimitExceptionHandler`
  (`HIGHEST_PRECEDENCE`, like the other toolkit handlers). `enabled=false` switches the
  guard off; it is independent of `paging.enabled`. The defaults reject nothing the
  filtering module accepts today (`2048` equals `json-path-filter.max-length`).

### Added (`HeadersTooLargeException` recovery)

- **A response-header overflow is answered once, with a body.** New
  `Tmf630HeadersTooLargeRecoveryResolver` (`HandlerExceptionResolver`,
  `HIGHEST_PRECEDENCE`) recognises Tomcat's `HeadersTooLargeException` by class name,
  logs which header overflowed, resets the uncommitted response and answers a `500` TMF
  error body itself — chunked, because Tomcat leaves the failed attempt's output filter
  active and would corrupt any `Content-Length`-delimited body written afterwards. A
  committed response is left alone. Covers adopter-added headers and raised `Link`
  budgets that the two layers above do not.

## [3.2.2] - 2026-09-12

### Fixed (published Javadoc)

- **Three Javadoc errors in the published API docs.** The `@Tmf630Response` class docs used a
  heading level out of sequence; the pipeline sketch on
  `MongoSplitAwareFilterTranslator#translateAsPipeline` contained an unescaped `<…>` that
  rendered as a broken tag; and `Tmf630MongoSplitWriteExecutor#removeChild` linked to
  `reindexChildren` with the wrong signature, so the link was dead. The Javadoc build now
  reports no errors. Documentation only; no code changed.

## [3.2.1] - 2026-09-12

### Fixed (regular-expression backtracking in filter / sort parsing)

- **JSONB `filter=` wrapper recognition no longer backtracks.** The `$[?(...)]` wrapper and
  the `length() == N` form were recognised by regular expressions whose adjacent optional
  whitespace made a failed match quadratic in the length of a whitespace run, so a crafted
  `filter=` value could burn CPU on the request thread (bounded in practice by the
  container's URL-length limit). They are now single-pass scans; the accepted grammar is
  unchanged.
- **A positional `[N]` in a correlated sort term is rejected as such even when the term
  contains a line break** (JPA and JSONB correlated sort). The former check could not see
  past a line break, so those terms fell through to a generic "malformed" rejection. The
  status stays `400`; the message now names the actual problem.

## [3.2.0] - 2026-09-12

### Added (`@Tmf630PassThrough` — per-handler query parameters the filter grammar leaves alone)

- **A handler can name exact query parameters that are not filters.** The filter resolvers
  read the whole query string, so a selector that is not an entity property (a mandatory
  branch/tag `version`, a derived `state`) used to answer `400` under
  `on-unknown-field: REJECT` even with a `@RequestParam` declared for it — the only ways out
  were `IGNORE` service-wide (silencing every typo) or a path variable. Now:

  ```java
  @GetMapping("/use-cases")
  @Tmf630PassThrough({"version"})
  Page<UseCase> list(
      @RequestParam(name = "version") String version,
      @QuerydslPredicate(root = UseCase.class) Predicate predicate,
      Pageable pageable);
  ```

- Honoured by both filter terminals (`@QuerydslPredicate`, `@Tmf630JsonbFilter`) and found on
  an API interface method as well as on the implementing method.
- Exact names only (`version.eq` is still a filter key); every other unknown name keeps its
  `REJECT`/`IGNORE` behavior; nothing global, no property, the reserved-name set is unchanged.
- API: `Tmf630FilterParser#parse(root, params, passThrough)` and
  `Tmf630JsonbClauseBuilder#build(domainType, params, passThrough)` overloads; the existing
  2-argument forms are unchanged.

### Changed (unknown plain sort keys rejected against the handler's filter root)

- **An unknown plain `sort=` key now answers `400` on handlers that bind a filter root** — a
  `@QuerydslPredicate(root = X)` or `@Tmf630JsonbFilter(root = X)` parameter, including one
  declared on an API interface. The key is checked against `X` with the filter grammar's field
  resolver, after the nesting switch and `sort-allowlist`; the body is the existing TMF
  sort/paging error (*"Unknown sort property: `<key>`"*). Before, the same request failed in
  Spring Data on JPA (`PropertyReferenceException` → `500` through a service's catch-all).
- **Mongo and JSONB endpoints that silently ignored an unknown plain sort key now answer
  `400`** — a tightening in a minor release.
- **A sort key must now name a declared field of the root**, resolved exactly like a filter
  key: if you can filter on it, you can sort on it. A getter-only property that Spring Data
  accepted is now rejected with `400`.
- **Handlers without a filter root are unchanged.** No root is known there, so their sort
  keys are not checked: an unknown key still fails in Spring Data on JPA and is still ignored
  by Mongo and the JSONB executor. 3.2.0 is not "unknown sort key → `400` everywhere".
- Correlated sort terms (`field[key=value].leaf`, JsonPath) and the correlated executors are
  untouched.
- Extension point: the new `TmfSortKeyValidator` SPI (paging-sorting-core), contributed as a
  bean by the attribute-filtering autoconfiguration (`FilterRootSortKeyValidator`); declare a
  `TmfSortKeyValidator` bean of your own (e.g. `TmfSortKeyValidator.NONE`) to opt out. Filter
  bindings name their root through `Tmf630FilterRootLocator` beans. The sort/pageable
  resolvers gained constructors taking the validator; their existing constructors keep
  accepting every key.

## [3.1.1] - 2026-08-10

### Fixed (configured paging limits ignored on the plain-`Pageable` fallback path)

- **`default-limit` now applies when the client sends no paging parameters.** On a
  plain-`Pageable` endpoint, a request without `offset`/`limit` fell through to the
  Spring Data parent resolver, whose fallback is the hard-coded
  `PageRequest.of(0, 20)` — `opentmf.tmf630.paging.default-limit` (default 50) was
  never consulted on that path. The toolkit was also internally inconsistent:
  `TmfRichPageable` endpoints already honored the configured default. The constructor
  now propagates the settings into the parent via `setFallbackPageable(...)`.
  Behavioral consequence: endpoints that silently served 20 rows now serve the
  configured `default-limit` (50 out of the box) — the documented intent.
- **`max-limit` now caps Spring-grammar `?size=` requests.** Same omission, second
  facet: `setMaxPageSize(...)` was never configured, so `?page=`/`?size=` requests
  were capped by Spring's own 2000 instead of `opentmf.tmf630.paging.max-limit`
  (default 500). The TMF grammar (`limit=`) was already clamped correctly.
- Regression ITs: `Tmf630PagingConfiguredLimitsIT` pins both facets with
  deliberately non-default limits (7/9), plus a no-params case in
  `Tmf630PagingAutoConfigurationIT`. Two pre-existing tests that asserted the buggy
  `20` were corrected to the configured default.

## [3.1.0] - 2026-08-10

### Added (JSONB URL-binding bridge — `@Tmf630JsonbFilter`)

- **Transparent TMF-630 attribute filtering for `@Tmf630JsonbBacked` endpoints.** A
  controller now binds the full URL grammar with one annotation, mirroring the
  QueryDSL-side `@QuerydslPredicate` ergonomics:

  ```java
  @GetMapping
  @Tmf630Response
  Page<CommunicationMessage> search(
      @Tmf630JsonbFilter(root = CommunicationMessage.class) JsonbClause clause,
      TmfSort sort, Pageable pageable);
  ```

  Dot-suffix operators, Part 1 §4.4 encoded operator literals
  (`?dateTime%3E2013-04-20`, including the `;`-ORing form), comma/semicolon OR lists
  with escapes, allowlists, clause/value limits, `filter=` JsonPath (split-collection
  aware) and `filter.combineWithAttributes` all apply — hand-parsing filter params per
  service is no longer needed.
- **Backend-neutral parse core extracted.** Everything grammar-level moved out of
  `Tmf630PredicateArgumentResolver` into the new `Tmf630FilterParser`, producing a
  neutral AST (`Tmf630FilterExpression` / `Tmf630AttributeClause`); the QueryDSL
  resolver is now a thin terminal over it (public constructor unchanged, behavior
  unchanged — the pre-existing resolver IT suite passes as-is). The JSONB terminal
  (`Tmf630JsonbClauseBuilder`) consumes the same AST, resolves field paths and value
  coercion against the **domain type** with the same `FieldPathResolver` /
  `ValueConverter` the QueryDSL terminal uses, and composes `JsonbClause`s with
  identical repeated-value and combine-mode semantics.
- **`Tmf630FilterSettings` is now an application bean** (exposed
  `@ConditionalOnMissingBean` by `tmf630-toolkit-attribute-filtering-autoconfigure`).
  The jsonb module's `JsonbPredicateFactory` / `JsonbSortBuilder` previously looked the
  settings up via `ObjectProvider` but no bean existed unless the service defined one
  by hand — `opentmf.tmf630.attribute-filtering.regex.enabled=true` silently did not
  reach the JSONB backend. Both backends now run on one settings source; all defaults
  are unchanged.
- **Parity is proven, not assumed:** a same-URLs-same-results IT battery
  (`Tmf630JsonbUrlBindingParityIT`) runs 30+ grammar cases against a QueryDSL endpoint
  and a JSONB endpoint over identically-seeded data in one Postgres and asserts equal
  statuses, equal id sets, and the semantically-expected ids. The one documented
  divergence — `.regex` rejecting on JPA (LIKE-semantics guard, see 3.0.0 notes) while
  running natively on JSONB — is pinned as a divergence test.
- Nested field paths on JSONB endpoints are gated by
  `opentmf.tmf630.attribute-filtering.allow-nested-paths-docdb` (default `true`) — a
  JSONB payload is document-shaped, so the DocDB policy applies, not the JPA one.
- Strictness fix: an invalid `filter.combineWithAttributes` value now rejects with 400
  unconditionally. Previously it was silently ignored when only one of the two filter
  sides (attributes / `filter=`) produced a predicate.

### Changed (Jackson 3 migration — `tmf630-toolkit-jsonb`)

- **The jsonb module now runs on Jackson 3 (`tools.jackson`).** All payload
  (de)serialization — `Tmf630JsonbFilterExecutor`, `Tmf630JsonbWriteExecutor`,
  `Tmf630JsonbVersionResolver`, `Tmf630JsonbSubResourceController` — consumes a
  **`tools.jackson.databind.ObjectMapper`** instead of the legacy Jackson 2
  (`com.fasterxml.jackson.databind`) mapper. The module no longer forces a
  Jackson 2 mapper bean onto consumers: Spring Boot 4 auto-configures a
  `JsonMapper` (an `ObjectMapper` subtype) out of the box, so a Boot 4 service
  needs zero extra wiring. Spring Boot 3 consumers must add
  `tools.jackson.core:jackson-databind` and declare a `JsonMapper` bean.
- **Missing-mapper boot failure is now named and actionable.** The auto-config
  resolves the mapper via `ObjectProvider`; when no Jackson 3 `ObjectMapper`
  bean exists, the boot fails with `Tmf630JsonbConfigurationException`
  explaining exactly which bean is missing and how each Boot generation
  provides it — instead of a generic `NoSuchBeanDefinitionException`.
- **Payload (de)serialization failures now surface as
  `Tmf630JsonbSerializationException`** (new, `RuntimeException`-based) instead
  of `java.io.UncheckedIOException`. Jackson 3 exceptions are unchecked and no
  longer `IOException`-based, so the old wrapper type was untenable. Services
  that caught `UncheckedIOException` around jsonb executor calls must switch to
  the new type. Serialized payload **bytes are unchanged** across the migration
  — pinned by a round-trip IT (`@JsonInclude`/`@JsonIgnoreProperties` semantics
  carry over; the shared `com.fasterxml.jackson.annotation` namespace works
  with both Jackson lines).
- **Jackson 2 is now banned in the jsonb module's sources** — an import-guard
  test (`Jackson2ImportGuardTest`) fails the build on any
  `com.fasterxml.jackson.databind` / `.core` import (the shared
  `com.fasterxml.jackson.annotation` namespace stays legal).
- **`tmf630-toolkit-mongo-split-collection` no longer declares
  `com.fasterxml.jackson.core:jackson-databind`.** The dependency was
  compile-scope but entirely unused by the module's main sources; consumers
  that (incorrectly) relied on it transitively must declare their own Jackson
  dependency.

## [3.0.1] - 2026-08-05

### Fixed (regex / LIKE-family on polymorphic value fields — v3.0.1)

- **`.regex` / `.regexi` / LIKE-family now accept polymorphic (`Object` /
  `Serializable`) fields on Mongo and JSONB backends.** TMF-620 catalog and
  similar TMF-domain models declare `productSpecCharacteristicValue.value` (and
  analogous polymorphic scalar fields) as `Object` so the same DTO can carry
  String / Number / Boolean depending on `valueType`. Before this fix,
  `PredicateFactory.validateRegex` / `PredicateFactory.string(...)` rejected
  those with HTTP 400 (`Regex only supported for String fields: ...`) even
  though Mongo's `$regex` and JSONB text extraction both handle mixed-type
  values natively (non-string values silently don't match). The static-type
  gate now accepts `String`, `Object`, and `Serializable`; genuinely-typed
  non-string fields (`Integer status`, `OffsetDateTime createdAt`, etc.) still
  reject — the gate keeps doing useful work for those. Both the
  attribute-shorthand grammar (`characteristic.value.regex=...`) and the
  TMF-630 Part 6 JsonPath grammar
  (`filter=$[?(@.characteristic[*].value =~ /.../)]`) benefit at once — they
  share the same `PredicateFactory` code path.

- **JPA + polymorphic-field guard.** On JPA roots, `.regex` / LIKE-family on
  `Object` / `Serializable` fields still rejects — independent of the
  `allow-jpa-like-semantics` opt-in — because the ORM serializes such fields
  as a JSON blob and the emitted `LIKE` / regex would match against JSON
  quotes and structural characters, not the value. The rejection message
  points at `@Tmf630JsonbBacked` as the designed escape for polymorphic-value
  semantics on a relational DB.

- **JSONB backend was already correct** and required no code change — its
  `JsonbPredicateFactory` has no static-type gate (JSONB storage is untyped;
  `payload->>'field' ~ ?` evaluates text-vs-text natively). A regression pin
  in `Tmf630JsonbFilterExecutorIT` (`regexOnPolymorphicObjectField`) exercises
  the Postgres round-trip with a mixed-value seed to keep the "same predicate
  factory call works across backends" invariant explicit.

## [3.0.0] - 2026-07-26

### Added (positional `[N]` in JPA `filter=` with `@OrderColumn` — v3.0.0)

- **`filter=$[?(@.hopField[N].leaf == literal)]` now supported on JPA** — compiles
  to a correlated `EXISTS` subquery keyed on JPQL's `INDEX(alias)` function:
  ```sql
  WHERE EXISTS (
    SELECT 1 FROM parent.hopField alias
    WHERE INDEX(alias) = N AND alias.leaf = <literal>
  )
  ```
  Portable across every Hibernate-supported dialect — no `ROW_NUMBER()` /
  `LATERAL` / `TOP N` split.

- **Prerequisite: `@OrderColumn` on the collection.** Element position is
  undefined on a plain `@OneToMany` (SQL doesn't guarantee row order); the caller
  opts into ordered persistence by annotating the collection with `@OrderColumn`.
  When missing, the filter is rejected with an actionable 400 naming the exact
  annotation and pointing at the keyed-match alternative (row 7 in the capability
  matrix).

- **Scope in v3.0.0:** single-hop positional (`hopField[N].leaf`). Nested
  positional (`hopField[N].sub[M].leaf`) and positional after a scalar hop
  (`parent.child[N].leaf`) still reject with a specific "not yet supported"
  message pointing at the JSONB backend for the full grammar.

- **Capability matrix reworded:** rows 7 and 8 now read as `✓ Yes` with a
  prerequisite (JOIN-mapped for row 7; `@OrderColumn` for row 8) instead of the
  earlier `~ Partial` / `✗ No` framing. The implementation was already complete
  in each case — the caller-side schema is the gate, not toolkit incompleteness.

### Added (JPA correlated sort — pragmatic parity with Mongo — v3.0.0)

- **Multi-hop chains on JPA rich sort** —
  `tmf630-toolkit-jpa-correlated-sort` now accepts
  `sort=a[k1=v1].b[k2=v2].leaf` (any depth), compiling each chain to a correlated
  subquery with chained JPQL joins:
  ```sql
  ORDER BY (
    SELECT [MIN|MAX](aliasN.leafField)
    FROM parent.hopField0 alias0
    JOIN alias0.hopField1 alias1
    ...
    WHERE alias0.matchKey0 = 'val0' AND alias1.matchKey1 = 'val1' AND ...
  ) ASC|DESC [NULLS LAST]
  ```
  Each hop field must be a JOIN-mapped association
  (`@OneToMany`/`@ManyToMany`/`@ElementCollection`); non-collection or non-mapped
  fields are rejected with an actionable message.

- **Explicit `min()` / `max()` aggregator wrappers** —
  `sort=min(items[sku=A].price)` / `sort=max(...)`. Direction is orthogonal to the
  aggregator: `sort=-min(x)` means "descending order of the per-parent min".

- **Direction-aware implicit reducer** — when the caller omits `min()`/`max()` and
  the hop chain matches multiple children, the executor silently reduces via `MIN`
  (ASC direction) or `MAX` (DESC), mirroring
  `Tmf630MongoCorrelatedSortExecutor`'s direction-aware `$min`/`$max`. This
  replaces the previous behavior of raising Hibernate's "scalar subquery returned
  more than one row" error.

- **`nulls-last` parity across term kinds** — the `opentmf.tmf630.paging.nulls-last`
  flag now takes effect on rich sort subqueries too (was already true; documented
  here for clarity). QueryDSL emits `NULLS LAST` uniformly; Hibernate handles
  dialect emulation.

Still deliberately rejected on JPA with actionable messages: positional `[N]`
(non-portable across dialects), wildcards `[*]` (use explicit `min()`/`max()`),
coercions `num()`/`str()`/`date()` (dialect divergence), and full JsonPath sort
grammar `$.arr[?(...)].leaf` (needs a JsonPath-predicate → SQL-WHERE mini-DSL that
belongs on the JSONB backend). These rejections point users at the JSONB backend
where the full grammar is native.

### Added (entity versioning — TMF-630 Part 4 §2 — v3.0.0)

- **`TmfVersionedId` record + argument resolver** —
  {@code tmf630-toolkit-paging-sorting-core} now parses the TMF-630 Part 4 §2.5
  version-directed path form. Two shapes:
  - Bare logical id: {@code /VirtualStorage} → {@code
    TmfVersionedId("VirtualStorage", Optional.empty())}
  - Version-directed: {@code /VirtualStorage:(version=1.0)} → {@code
    TmfVersionedId("VirtualStorage", Optional.of("1.0"))}

  Only the colon-prefixed lowercase {@code :(version=X)} spelling — the canonical
  form — is accepted. The typo spellings that appear in the Part 4 §2.5 example
  ({@code /X(Version=1.0)}, {@code /X:(Version=1.0)}) are rejected with a
  {@code TmfPagingException} (400) so consumers can't rely on lenient parsing.

  Auto-wired by {@code Tmf630WebMvcConfigurer}: any
  {@code @PathVariable(...) TmfVersionedId ref} controller parameter is bound
  automatically.

- **`@Tmf630Versioned(idField, versionField, versionOrder)` annotation** — marks a
  domain/entity type as version-carrying per TMF-630 Part 4 §2 semantics. Three
  ordering modes:
  - {@code LEX} (default) — lexicographic string ordering. Fast; single-row DB
    fetch. Trap: {@code "1.10" < "1.9"} lexically.
  - {@code NUMERIC_STRING} — DNext-convention numeric versions ({@code "0", "1",
    "13", "28"}). Parses each value as an integer. In-JVM sort — fetches all rows
    for the logical id, picks max locally.
  - {@code SEMVER} — dot-separated component-wise integer compare
    ({@code "1.9" < "1.10" < "2.0"}). In-JVM sort. Handles arbitrary depth;
    non-parseable components fall back to lex.

- **`Tmf630VersionResolver` interface** with three-method API:
  - {@code resolveLatest(Class type, String logicalId)} → max version for the id
  - {@code resolveSpecific(Class type, String logicalId, String version)} → exact
    (id, version) pair
  - {@code resolveOrLatest(Class type, TmfVersionedId ref)} → default-method
    dispatcher (specific when {@code ref.version()} is present, latest otherwise)

  Consumer autowires one bean per backend (Shape B — one bean, type passed at
  call). Matches every other cross-type helper in the toolkit.

- **Three per-backend implementations:**
  - {@code Tmf630JpaVersionResolver} in {@code tmf630-toolkit-jpa-correlated-sort}
    — builds a JPQL query against the JPA-managed entity.
  - {@code Tmf630MongoVersionResolver} in {@code tmf630-toolkit-mongo-aggregation}
    — uses {@code MongoOperations.find(Query.where(idField).is(logicalId),
    type)}.
  - {@code Tmf630JsonbVersionResolver} in {@code tmf630-toolkit-jsonb} — issues
    {@code SELECT payload FROM &lt;table&gt; WHERE payload->>'idField' = ?} via
    {@code JdbcClient}, deserialises via the toolkit's {@code ObjectMapper}.

  All three use the same uniform "fetch matching rows, sort in JVM via
  {@code VersionComparators}, pick max" strategy. Cost is O(N) rows per lookup
  where N is version count per logical id — acceptable for typical PLM
  cardinalities (single digits per logical id); documented on
  {@code VersionOrder} javadoc.

- **Coverage:**
  - Core (paging-sorting-core): 10 {@code TmfVersionedIdTest} + 9
    {@code VersionComparatorsTest} + 3 default-method dispatch tests + 4
    argument-resolver tests. Total core test count: 140 → 166.
  - JPA IT: 6 real-Postgres scenarios (latest/specific/dispatch/scoping).
  - Mongo IT: 6 real-Mongo scenarios exercising NUMERIC_STRING ordering.
  - JSONB IT: 6 real-Postgres scenarios exercising SEMVER ordering.

- **What was deliberately NOT built** (application concerns, kept out of scope):
  - POST "create new version" write helper — application concern, DB unique
    index on {@code (id, version)} handles conflicts.
  - PATCH "target specific version" write helper — the resolver returns the
    target row; the developer's existing write path applies the change.
  - RBAC per §2.6 — access control is out of scope for a query-side toolkit.

### Added (shape-selection router — Mongo API ergonomics — v3.0.0)

- **`MongoSplitAwareFilterTranslator.route(parentType, filterExpression)`** —
  the recommended Mongo entry point going forward. Dispatches on the filter's
  decomposition shape and returns a `SplitAwareAggregation` uniformly, so
  callers don't have to reason about which of the four pre-existing entry
  points fits their filter.

  Routing table (deterministic, no perf-based decisions):
  - Blank filter → `null` (caller uses their normal filter path).
  - Parent-only filter → `null` (our parent-side translator is a strict
    subset of the caller's full TMF grammar; defer to them).
  - AND-shaped decomposition with at least one split → parent-first
    `$lookup` pipeline via `translateAsPipeline(...)`, targeting the
    parent collection.
  - OR-shaped decomposition with at least one split → `$unionWith`
    pipeline via `translateAsUnionWithAggregation(...)`, targeting whatever
    collection the `$unionWith` shape selected (parent or first split's
    child).

  Item-first (`translateAsItemFirstAggregation`) is intentionally never
  auto-selected — it's a per-query performance override callers opt into
  explicitly after measurement, not a routing default.

  Closes the ergonomic gap between the JSONB and Mongo split modules:
  JSONB has always been "one call returns a runnable clause"
  (`splitAwareTranslator.translate(...)` + `executor.findAll(...)`);
  Mongo now offers the same shape via
  `router.route(...)` + `mongoOperations.aggregate(...)`. Developers no
  longer need to reason about the four pipeline shapes — the router picks.

  The pre-existing entry points (`translate`, `translateAsPipeline`,
  `translateAsItemFirstAggregation`, `translateAsUnionWithAggregation`)
  stay in place for callers who need explicit control (e.g. forcing
  item-first for perf, or wiring parent-first through a QueryDSL repository
  that consumes `Criteria`).

  Coverage: 4 new unit tests on the routing table (blank → null,
  parent-only → null, AND → parent-first shape asserted on emitted BSON,
  OR → `$unionWith` shape asserted on emitted BSON) + 2 real-Mongo IT
  scenarios (AND and OR end-to-end via the router). Module test count:
  90 → 96.

### Changed / Added (sub-endpoint TMF conformance by default + split-child truncation signal — v3.0.0)

- **Sub-endpoint base classes now carry `@Tmf630Response` on their handlers.**
  Both `Tmf630JsonbSubResourceController.listChildren` /  `.getChild` and
  `Tmf630MongoSubResourceController.listChildren` / `.getChild` now declare
  `@Tmf630Response` directly. Concrete subclasses get TMF-conformant
  pagination headers ({@code Content-Range}, {@code X-Total-Count},
  {@code X-Result-Count}), HTTP status resolution (200/206/416), and
  {@code fields=} query-parameter field selection <strong>by default</strong>
  — no need to remember to annotate the subclass. Subclasses can still
  override the depth via method-level `@Tmf630Response(depth = ...)`.

  Previously the base javadoc suggested subclasses add it themselves; that's
  underbaked (silent TMF-conformance drop when the developer forgets).

- **`Tmf630JsonbSplitChildCounter` / `Tmf630MongoSplitChildCounter` —
  true child-count helpers.** Closes the JSONB design doc §3.4 promise of
  the {@code X-Total-Count-<ChildName>} header. Both counters expose:
  - `count(parentType, parentId, childType) → ChildCountInfo(trueCount,
    maxInlineItems)` — single parent; `info.truncated()` returns whether
    the merged inline response was capped.
  - `countAll(parentType, parentIds, childType) → Map<String, Long>` —
    batch variant for list responses; missing parents map to `0L` so the
    caller iterates uniformly. JSONB path uses one grouped
    `SELECT COUNT(*) GROUP BY parent_id`; Mongo path uses one aggregation
    `$match` + `$group`.

  Wired as auto-configured beans. Not baked into the executor or advice on
  purpose — header emission is a controller-layer concern. The developer
  fetches the counts and emits the header in whatever style fits their
  controller (`HttpServletResponse.setHeader`,
  `ResponseEntity.header(...)`, etc.).

  Coverage: 4 new IT scenarios (2 per backend: single-parent truncated
  flag, batch with missing parents mapped to zero).

### Added (top-level OR across parent + split, plus `$unionWith` shape — v3.0.0)

- **`TmfSplitFilterDecomposer` now accepts top-level `||`.** The returned
  `Decomposition` carries a new `Combinator` field (AND or OR) so backend
  translators know how to compose the parts. Mixed top-level `&&` and `||`
  in the same expression are rejected (operator-precedence parsing is not
  supported; parenthesise inside a single top-level conjunct instead). `||`
  *inside* a split's inner predicate remains legal — only top-level shape
  changes semantics.

- **`JsonbSplitAwareFilterTranslator` composes AND or OR based on the new
  combinator.** Uses `JsonbClause.and(...)` when the decomposition is AND-shaped
  (previous behavior), `JsonbClause.or(...)` when OR-shaped. Emitted SQL for a
  filter like `$[?(@.status == 'CANCELLED' || @.items[?(@.state == 'PENDING')])]`
  becomes:

      (jsonb_path_exists(payload, ?::jsonpath)
       OR EXISTS (SELECT 1 FROM split_order_item
                  WHERE parent_id = split_order_row.id
                  AND jsonb_path_exists(payload, ?::jsonpath)))

  Postgres's native `OR` does all the work; no new SQL construct needed on
  the JSONB side.

- **`UnionWithAggregationPipelineBuilder` — third Mongo aggregation shape.**
  Emits a `$unionWith`-based pipeline for OR-shaped filters. When a
  parent-only conjunct exists, starts on the parent collection with a
  `$match` and `$unionWith`es each split's result set. When no parent-only
  conjunct exists, starts on the first split's child collection with its
  full item-first-style sub-pipeline inline, then `$unionWith`es any
  remaining splits. Both shapes end with a dedup `$group + $replaceRoot`
  pair so parents matching multiple disjuncts appear once.

  **Transaction caveat:** Mongo forbids `$unionWith` inside a multi-document
  transaction. Callers running under `@Transactional` with a
  `MongoTransactionManager` must execute this pipeline outside the transaction.
  Parent-first `$lookup` composition (transaction-legal) cannot express OR
  across collections in a single pipeline, so callers needing both OR-of-splits
  and full transactional atomicity would have to fall back to multiple queries.

- **New entry point on `MongoSplitAwareFilterTranslator`:**
  `translateAsUnionWithAggregation(parentType, filter)` returns a
  `SplitAwareAggregation` (pipeline + target collection). Accepts only
  OR-shaped decompositions; rejects AND-shaped with a pointer to
  `translateAsPipeline(...)`.

- **`translate(...)` and `translateAsPipeline(...)` reject OR-shaped inputs**
  with an actionable message pointing to `translateAsUnionWithAggregation(...)`.
  Neither shape can compose across collections in a single pipeline.

  Coverage: 5 new decomposer unit tests (top-level OR accepted, two splits
  OR'd, parent-only OR rewrapped, mixed AND/OR rejected, plain AND still
  reports Combinator.AND). 5 new `UnionWithAggregationPipelineBuilder` unit
  tests (no-split validation, parent+one-split shape, no-parent two-splits
  shape, inner pipeline mirrors item-first, dedup stage). 3 real-Mongo IT
  scenarios (parent||split via `$unionWith`, two splits OR'd with no parent,
  dedup keeps a single row when both disjuncts match). 1 new JSONB IT
  scenario for the OR-shaped compound path. 4 new/updated unit tests on
  the two translators for the new rejection messaging and OR shape.

  Module test counts:
  - attribute-filtering-core: 171 → 175 (net +4; one rejection test swapped
    to acceptance)
  - jsonb: 166 → 168 (net +2; one rejection test swapped to acceptance)
  - mongo-split-collection: 71 → 88 (net +17; one rejection test swapped
    to 3 shape-specific rejections + new OR shape coverage + validation
    tests to keep branch coverage above 80%)

### Changed (generic parent+split predicate splitter — v3.0.0)

- **`TmfSplitFilterDecomposer` in `tmf630-toolkit-attribute-filtering-core`** —
  shared JsonPath filter decomposer used by both split-collection backends.
  Given a filter expression and the set of split-field names, returns a
  structured `Decomposition` with an optional parent-only sub-filter and one
  `SplitClauseRef` per top-level split correlation. Purely AST manipulation,
  no backend concerns.

  Supported input shapes:
  - Parent-only: `$[?(@.status == 'X')]`
  - Single split correlation: `$[?(@.items[?(@.state == 'Y')])]`
  - Top-level `&&` conjunction of any number of parent clauses and any number
    of split correlations, e.g.:
    `$[?(@.status == 'X' && @.priority > 5 && @.items[?(@.state == 'Y')]
    && @.characteristic[?(@.name == 'color')])]`
  - Bare wrapper `[?(...)]` accepted alongside the `$`-prefixed form.

  Rejected with an actionable message:
  - Top-level `||` mixing parent-side and split-side (deferred).
  - Nested boolean subgroups containing a split reference (deferred; requires
    a full AST parser rather than the top-level split we do here).

  Legal: `||` inside a split's inner predicate; multiple correlations on the
  same field (different-item semantics).

  Coverage: 14 unit tests on the decomposer alone, exhaustively covering the
  legal and rejected shapes.

- **`JsonbSplitAwareFilterTranslator` — closes out Phase (c.2/c.3) to full cut.**
  Now consumes `TmfSplitFilterDecomposer` and composes the halves via
  `JsonbClause.and(...)` — a top-level `&& `-conjunction of parent clauses and
  split correlations translates to
  `(parent_jsonpath) AND EXISTS(...) [AND EXISTS(...)]`. Multiple split
  correlations on the same field become separate `EXISTS` subqueries
  (different-item semantics). Previously such compound filters were rejected
  with "outside the supported top-level array-correlation shape". That
  restriction is lifted (top-level `||` is still rejected, deferred).

- **`MongoSplitAwareFilterTranslator` — closes out Phase (d.2) to full cut.**
  Now consumes the same `TmfSplitFilterDecomposer`. Both `translate()` and
  `translateAsPipeline()` produce parent + split composition:
  - Criteria form: `Criteria.andOperator(parentCriteria, splitInCriterion,
    ...)` — one `_id IN (...)` per split correlation.
  - Aggregation-pipeline form: top-level `$match` for parent-only criteria,
    followed by one `$lookup` + retention `$match` + `$project` trio per
    split correlation.

  Parent-side criteria are produced by a second
  `SimpleMongoInnerPredicateTranslator` instance configured with an empty
  field prefix (parent docs have their fields at the top level, unlike the
  child wrapper docs where `payload.` prefixes everything).

  `translate()` and `translateAsPipeline()` still return `null` for
  parent-only filters — the caller's normal filter translator is a strict
  superset of ours for parent grammar, so we defer to it when there's no
  split-side work.

- **`SimpleMongoInnerPredicateTranslator` now accepts a field prefix at
  construction.** The single-arg constructor keeps the child-side default
  (`"payload."`). Consumers configuring a parent-side or otherwise-prefixed
  variant pass their own prefix.

### Added (MongoDB split-and-merge — v3.0.0 Phase (d), MVP first cut)

- **Phase (d.3) — item-first aggregation pipeline shape.** Second implementation
  of the three-shape router idea from the roadmap; complements
  `ParentFirstLookupPipelineBuilder`. Two new types:
  - `ItemFirstAggregationPipelineBuilder` — emits the pipeline
    `[ {$match: <child-criteria>}, {$group: {_id: "$parentId"}}, {$lookup:
    {from: "<parent>", localField: "_id", foreignField: "_id", as: "__P__"}},
    {$unwind: "$__P__"}, {$replaceRoot: {newRoot: "$__P__"}} ]`. Executes
    against the **child** collection, joins up to parents.
  - `SplitAwareAggregation` — small record packaging the built pipeline with
    its target collection name, so callers don't have to know that item-first
    runs on the child collection.

  New entry point on `MongoSplitAwareFilterTranslator`:
  - `translateAsItemFirstAggregation(parentType, filterExpression)` — returns
    `SplitAwareAggregation`. Supports exactly one top-level split correlation
    with no parent-only conjunct (single-selective-filter case). Rejects
    compound parent+split, multi-split, or parent-only inputs with a clear
    message pointing to `translateAsPipeline(...)` (the parent-first variant
    that handles those shapes).

  When to prefer item-first over parent-first: the parent set is large and
  the child filter is very selective. Item-first scans matching children
  only (typically a small fraction), groups them by parent id, then joins
  back — avoids visiting every parent doc, which parent-first with
  `$lookup` must do. When in doubt: keep the default parent-first; move to
  item-first only after measurement shows the pipeline as a bottleneck.

  Deliberately left for a follow-up router: heuristic selection between
  parent-first and item-first based on cardinality estimates. For now
  callers pick explicitly per request.

  Coverage: 7 unit tests on `ItemFirstAggregationPipelineBuilder` (stage
  order, `$match` payload prefix, `$group` key, `$lookup` join, `$unwind`,
  `$replaceRoot`, compound inner predicate) + 3 real-Mongo IT scenarios
  (routes to child collection and returns matching parents; parent-only
  input rejected; multi-split input rejected). Module test count:
  61 → 71.

- **Phase (d.3 + d.4) — parent-first `$lookup` aggregation with inner pipeline
  emission** (single-round-trip alternative to d.2's two-query approach). Two new
  types:
  - `MongoSplitPipelineBuilder` — strategy interface for turning a split-side
    filter into a Mongo `Aggregation` on the parent collection. Three shapes
    from the roadmap map to implementations; this cut ships one.
  - `ParentFirstLookupPipelineBuilder` — default `MongoSplitPipelineBuilder`
    for this MVP. Emits an extended `$lookup` whose inner pipeline enforces the
    parent-child correlation via `$expr: { $eq: ["$<parentIdField>", "$$pId"] }`
    plus the translated child-side criteria, terminated by `$limit: 1` so the
    join short-circuits at the first hit per parent. Post-stages retain only
    parents whose helper array is non-empty and strip the helper field from the
    projection.

  New API on `MongoSplitAwareFilterTranslator`:
  - `translateAsPipeline(parentType, filterExpression)` — returns the
    `Aggregation` (or `null` for parent-only filters, matching the existing
    `translate(...)` fall-back contract). Callers execute via
    `mongoOperations.aggregate(pipeline, "<parentCollection>",
    <ParentType>.class).getMappedResults()`.

  Compared to today's d.2 codepath:
  - **One round trip vs. two** — no distinct query then `$in`.
  - **No `$in` list to overflow** at pathological cardinalities (100k+ matching
    parents no longer risks BSON size limits or query-planner surprises).
  - **Same-element correlation preserved** — compound child predicates
    (`state == 'PENDING' && priority > 5`) evaluate on a single child doc
    inside the `$lookup` inner pipeline.

  The existing two-round-trip `translate(...)` API is retained: consumers with
  a QueryDSL-driven parent repository can still use it; new integrations
  should prefer `translateAsPipeline(...)`.

  Deferred to later d.x cuts under the same 3.0.0-SNAPSHOT:
  - Item-first (`$match` on children → `$group parentId` → `$lookup` back to
    parent → `$replaceRoot`) — better when the parent set is large and the
    child filter is very selective.
  - `$unionWith` fallback shape — for pipelines that must compose across
    collections outside a transaction.

  Coverage: 6 unit tests on `ParentFirstLookupPipelineBuilder` (stage order,
  `$lookup` targets and let, inner pipeline shape with `$expr`/inner match/
  `$limit`, retention `$match` on non-empty helper array, `$project` strip of
  helper, compound `&&` inner predicate) + 4 real-Mongo IT scenarios via
  `Tmf630MongoSplitCollectionIT` (pipeline routes and returns matching parents,
  same-element correlation with two-condition predicate, no-match empty result,
  parent-only filter returns `null`). Module test count: 48 → 58.

- **Phase (d.6) — per-item PATCH primitives + reconciling save for Mongo.** Rounds
  out the write story beyond `saveWithSplits` + `appendChild`. Three new methods
  on `Tmf630MongoSplitWriteExecutor` (parallel to c.6-full for JSONB):
  - `updateChild(parentType, parentId, itemId, updatedChild)` — `$set`s the
    wrapper doc's {@code payload} sub-document for one child; preserves
    `itemOrder`. Returns the modified count (1 on success, 0 if not found).
  - `removeChild(parentType, parentId, itemId, childType)` — deletes one wrapper
    doc; does not renumber remaining children. Returns the deleted count.
  - `reindexChildren(parentType, parentId, childType)` — compacts `itemOrder`
    to `0..N-1` in current order. Housekeeping for after a series of removes.
  - `saveWithSplitsReconciled(parent)` — same final state as `saveWithSplits`
    but only touches wrapper docs that actually changed (insert new, update
    changed payload/itemOrder, delete absent, leave unchanged alone). Avoids
    the remove-all + insert-all churn on large parents where only a few
    children moved.

  Coverage: 6 new real-Mongo IT scenarios via `Tmf630MongoSplitCollectionIT`
  (update in place, update-missing 0, remove one, remove-missing 0, reindex
  after gaps, reconciled convergence across add/modify/drop). Module test
  count: 42 → 48.

- **`MongoSplitAwareFilterTranslator` — split-aware URL filter routing for Mongo**
  (Phase d.2, first cut). Given a JsonPath `filter=` expression that references a
  `@Tmf630MongoSplitCollection` field, resolves the parent set via a two-step
  child-lookup and returns a parent-side `Criteria.where("_id").in(<parentIds>)`
  that the consumer combines with their normal parent-endpoint query.

  Supported filter shapes (mirror JSONB c.2/c.3):
  - **Parent-only** filter (`$[?(@.status == 'X')]`) → returns `null`, signalling
    the caller to fall back to its normal filter path.
  - **Top-level array correlation into one split field**
    (`$[?(@.items[?(@.state == 'PENDING')])]`) → resolves to a parent-side
    criterion. **Same-element correlation guaranteed** by construction: the inner
    predicate translates to a Mongo `Criteria` on the child collection, so all
    conjuncts (`&&`) must hold on a single child document.

  Rejected with clear message (deferred to later d.x cuts):
  - **Compound predicates mixing parent + split fields** at the top level
    (`$[?(@.status == 'X' && @.items[?(...)])]`) — needs the generic
    predicate-splitter that will land alongside c.2/c.3's full cut.

  Inner-predicate translation is pluggable via a `MongoInnerPredicateTranslator`
  bean. The default `SimpleMongoInnerPredicateTranslator` covers the common
  grammar subset: dotted field paths, string and numeric literals, comparison
  operators `== != < <= > >=`, boolean `&&` / `||` composition, parenthesised
  grouping. Consumers needing richer grammar (regex, existence checks, functions,
  nested `[?(...)]`) plug in their own implementation.

  This is intentionally simpler than the full `$lookup`-based aggregation router
  planned for Phase (d.3) — it works today with correct semantics at the cost of
  an extra distinct query per request. When d.3 lands, the aggregation router
  will replace this codepath with a single-round-trip pipeline.

  Coverage: 11 unit tests on `SimpleMongoInnerPredicateTranslator` (all 6
  comparison operators, `&&`/`||` composition, parenthesised grouping, empty and
  unparseable inputs, unclosed parens) + 5 unit tests on
  `MongoSplitAwareFilterTranslator` (routing decisions, unknown parent type,
  compound rejection) + 3 real-Mongo IT scenarios via
  `Tmf630MongoSplitCollectionIT` (item-side match returns the right parent set,
  same-element correlation semantics with two-condition predicate that no single
  child satisfies, empty child match returns empty parent set). Total Mongo
  split-module test count: 42.

  **Bugfix in the routing regex** landed under the same commit: initial cut used
  `Set.of(...)` for the alternation forms, whose iteration order is
  non-deterministic. That shifted capture-group numbering across JVM runs, so
  `matcher.group(1)` was sometimes null. Replaced with a single unified pattern
  using an optional `$?` prefix — one capture group, deterministic numbering.

- **New module `tmf630-toolkit-mongo-split-collection`** — the Mongo mirror of
  `tmf630-toolkit-jsonb`'s split-and-merge feature set. Enables an
  annotation-driven "parent doc with a large child collection lifted into a
  companion collection" pattern for MongoDB, so services that own PIA-scale
  entities (SDWAN service orders with hundreds of order items per parent) can
  express the split at the domain-model level instead of hand-rolling the
  storage sharding, back-reference bookkeeping, and sub-endpoint controllers.

  Two new annotations:

  - `@Tmf630MongoSplitBacked` — type-level opt-in on the parent domain
    document. Documents without it are ignored by the split module and use
    Spring Data Mongo's default embedding behavior. Mirrors
    `@Tmf630JsonbBacked`.
  - `@Tmf630MongoSplitCollection(childCollection=..., childType=...,
    maxInlineItems=100, parentIdField=..., itemIdField=..., itemOrderField=...,
    payloadField=...)` — field-level annotation on a collection-typed field of
    the parent, declaring how to route it into a companion Mongo collection.
    URL grammar and response contract mirror
    `@Tmf630JsonbSplitCollection`; only the storage engine and index
    conventions differ.

  Runtime components:

  - `MongoSplitEntityRegistry` — one-shot boot-time scan of the Mongo mapping
    context; picks up every `@Tmf630MongoSplitBacked` type and caches its
    resolved metadata (collection name from `@Document`, id field, per-split
    child-collection settings). Lock-free `ConcurrentHashMap` reads
    thereafter.
  - `Tmf630MongoSplitWriteExecutor.saveWithSplits(parent)` — POST/PATCH-full-
    document write: strips the split fields off the parent, upserts the slim
    parent into its collection, wipes the parent's existing children in each
    split collection, and inserts the new children as wrapper documents
    `{_id: ObjectId, parentId, itemId, itemOrder, payload: <child BSON>}`.
    The parent instance is restored to its original shape after persistence
    so callers can keep using it. `@Transactional` — atomicity requires a
    replica set with a `MongoTransactionManager` bean; standalone Mongo runs
    non-atomically (documented caveat).
  - `Tmf630MongoSplitWriteExecutor.appendChild(parentType, parentId, child)`
    — optimised path for the JSON-Patch `add /items/-` case. Assigns
    `itemOrder` from the current per-parent child count.
  - `Tmf630MongoSplitReadMerger.merge(parent)` — read-side counterpart:
    fetches up to `maxInlineItems` children per split collection ordered by
    `itemOrder`, deserialises them from wrapper docs, and populates the
    parent's split fields. No-op on untracked types so it's safe to call in
    generic paths.
  - `Tmf630MongoSubResourceController<C, P>` — abstract base for
    sub-endpoints; developer declares a thin `@RestController` subclass with
    concrete `C`/`P` types and gets paginated `GET /` and single-item
    `GET /{itemId}` handlers for free. Mirrors the JSONB module's
    `Tmf630JsonbSubResourceController` exactly at the URL contract level.

  **Wrapper-document design decision.** The child collection stores each
  child as `{_id: ObjectId, parentId, itemId, itemOrder, payload: <child
  BSON>}` rather than spreading the child's fields at the top level. This
  sidesteps Spring Data Mongo's mandatory `id ↔ _id` field mapping — the
  child POJO's own `id` field is preserved verbatim inside `payload`, while
  the wrapper's `_id` is a fresh Mongo-managed ObjectId. Cross-parent
  `itemId` collisions are impossible-by-construction, and no
  `@Field`/`@Id`/`@Document` annotation is required on the child POJO. The
  shape mirrors the JSONB module's row-with-payload design, so the two
  backends can be reasoned about uniformly.

  Auto-config: `Tmf630MongoSplitCollectionAutoConfiguration`, ordered
  `afterName` `MongoAutoConfiguration` and `MongoDataAutoConfiguration` so
  `MongoOperations`/`MongoMappingContext` are available when our bean
  definitions register. Depends only on `spring-data-mongodb` — no coupling
  to any specific Mongo driver version or app framework beyond what
  spring-data-mongodb itself requires.

  Coverage: 10 real-Mongo IT scenarios via `Tmf630MongoSplitCollectionIT`
  (registry discovery, save round-trip, resave full-replace, appendChild
  positional order, auto-assigned child ids for identity-less children,
  sub-endpoint paged listing, sub-endpoint single-item lookup + 404, empty
  child list, no-op merge on untracked type, cap-at-maxInlineItems merge)
  plus 20 unit tests on the registry, metadata helpers, and read merger
  with mocked `MongoOperations`. Total module test count: 30.

  Explicit out-of-scope for this MVP first-cut (deferred to later d.x
  sub-milestones — c-series pattern):

  - **d.2** — split-aware URL filter routing. The c.2/c.3 predicate splitter
    is currently Postgres-specific; generalising it and porting to a Mongo
    aggregation predicate is the largest remaining chunk.
  - **d.3** — three-shape aggregation router (item-first
    `$match`→`$group`→`$lookup`; parent-first `$lookup` with inner pipeline;
    `$unionWith` fallback outside a transaction). PIA's
    `MongoAggregationBuilderForProductOrder` remains the reference.
  - **d.4** — `$lookup` inner-pipeline emission for cross-collection joins
    that include per-parent `$sort` + `$limit` inside the join.
  - **d.6** — PATCH ops beyond `saveWithSplits`: per-item `replace`,
    `remove`, and reconciling-diff on the child collection.

  Follow-up cuts will land these under the same v3.0.0 SNAPSHOT before
  release.

### Added (PostgreSQL-with-JSONB split-and-merge — v3.0.0 Phase (c), incremental)

- **Phase (c.6, full) — per-item PATCH primitives + reconciling save for JSONB.**
  Closes out c.6's remaining scope. Three new methods on
  `Tmf630JsonbWriteExecutor`:
  - `updateChild(parentDomainType, parentId, itemId, updatedChild)` — `UPDATE`
    the child row's payload in-place; preserves `item_order`. Returns the
    affected-row count (1 on success, 0 if not found).
  - `removeChild(parentDomainType, parentId, itemId, childType)` — `DELETE`
    one child row; does not renumber remaining children. Returns the
    affected-row count.
  - `reindexChildren(parentDomainType, parentId, childType)` — reassigns
    `item_order` to `0..N-1` in current order. Optional housekeeping after a
    series of removes that left gaps.
  - `saveWithSplitsReconciled(domain)` — same final state as `saveWithSplits`
    but only touches rows that actually changed: `INSERT` new, `UPDATE`
    changed payload/item_order, `DELETE` absent, leave unchanged alone.
    Avoids the DELETE-all + INSERT-all churn on large parents.

  Payload equality uses textual comparison first, falls back to structural
  Jackson tree equality (whitespace/key-order tolerant) via the executor's
  own `ObjectMapper` — same shape as the reader's other Jackson paths.

  Coverage: 6 new real-Postgres IT scenarios via
  `Tmf630JsonbSplitCollectionIT` (update in place preserves order,
  update-missing 0, remove one, remove-missing 0, reindex compacts gaps,
  reconciled convergence across add/modify/drop). Total JSONB module test
  count: 158 → 164.

- **`Tmf630JsonbSplitScaleIT` — SDWAN-scale parity IT** (Phase c.7, closing
  out Phase (c)). Seeds 500 split children per parent (the PIA-observed
  SDWAN scale reference point) and verifies correctness at scale — not
  performance. Four scenarios: (1) read-merge at parent level caps inline
  items at `maxInlineItems=100` regardless of the true child count in the
  DB; (2) sub-endpoint (c.5) paginates through all 500 items without loss,
  duplication, or ordering breakage; (3) split-aware filter (c.2 + c.3)
  routes item-side predicates to the child table and returns the correct
  parent set at scale (two 500-item parents, filter selects only one);
  (4) `ON DELETE CASCADE` removes all 500 children in one round-trip.

  Explicit non-goal: this is not a performance benchmark. `EXPLAIN ANALYZE`
  and latency budgets belong in a separate perf suite gated behind a Maven
  profile, not in every `mvn verify`. Total JSONB module test count: 158.

  With c.7, all seven sub-milestones of Phase (c) are done.

- **`JsonbSplitAwareFilterTranslator` — split-aware URL filter routing**
  (Phases c.2 + c.3, first cut). Routes filters that target a
  `@Tmf630JsonbSplitCollection` field to a correlated `EXISTS` subquery on
  the child table, since after the split the field no longer lives in the
  parent's payload. Parent-only filters delegate unchanged to the base
  `JsonbJsonPathTranslator`.

  Supported filter shapes:
  - **Parent-only** (unchanged): `$[?(@.status == 'X')]` → base translator.
  - **Top-level array correlation into one split field**:
    `$[?(@.items[?(@.state == 'X')])]` → `EXISTS (SELECT 1 FROM order_item
    WHERE parent_id = order_row.id AND jsonb_path_exists(payload, ?))`.
    Inner predicate flows through the base translator so its full grammar
    (compound `&&`/`||`, quotes, nested handling) is available inside the
    child predicate. **Same-element correlation guaranteed** — one EXISTS
    subquery, one WHERE clause, one implicit alias for the child row.

  Rejected with clear message (deferred to later c.x cuts):
  - **Compound predicates mixing parent + split fields** at the top level,
    e.g. `$[?(@.status == 'X' && @.items[?(...)])]`. Handling these
    requires a real predicate splitter (walk the parsed AST, group by
    target-table, recombine with correct SQL logic). For now: use the
    sub-endpoint (c.5) with its own filter=, or restructure the URL.
  - **Non-default child payload column names** — the base translator emits
    `jsonb_path_exists(payload, ...)` literally; supporting a differently
    named column needs per-split translator wiring.

  Assumes parent row PK is named `id` (TMF convention). The `parent_id`
  column on the child table is configurable per annotation; the parent-side
  reference is hard-coded to `<tableName>.id` for the first cut.

  Auto-wired via `Tmf630JsonbAutoConfiguration` alongside the other JSONB
  beans.

  10 unit tests on `JsonbSplitAwareFilterTranslator` + 2 real-Postgres IT
  scenarios via `Tmf630JsonbSplitCollectionIT` — item-side filter matching
  the expected parent set, same-element correlation (multi-condition item
  predicate that no single item satisfies correctly returns empty).
  Total JSONB module test count now 154.

- **`Tmf630JsonbSubResourceController<C, P>` — split-collection sub-endpoint
  base class** (Phase c.5 of V3 roadmap). Developer declares a thin subclass
  and gets the {@code GET /{parent}/{parentId}/{childRoute}} and
  {@code GET /{parent}/{parentId}/{childRoute}/{itemId}} routes for free:
  ```java
  @RestController
  @RequestMapping("/productOrder/{parentId}/productOrderItem")
  public class ProductOrderItemSubController
      extends Tmf630JsonbSubResourceController<ProductOrderItem, ProductOrder> {
    public ProductOrderItemSubController(
        JdbcClient jdbcClient, ObjectMapper objectMapper, JsonbEntityRegistry registry) {
      super(jdbcClient, objectMapper, registry, ProductOrderItem.class, ProductOrder.class);
    }
  }
  ```
  Base class handlers:
  - `GET /` — paged list of children scoped to `{parentId}`, ordered by
    `item_order`. Returns `Page<C>` with `totalElements` set to the count
    across all children (not just the current page).
  - `GET /{itemId}` — single child under the given parent, or 404.

  This is what over-cap parents need — if `maxInlineItems=100` and a parent
  has 500 children, the first 100 come inline via the merged
  parent response (c.4); the client uses the sub-endpoint to page through
  the remaining 400.

  Type parameters {@code C} (child) and {@code P} (parent) passed explicitly
  at construction to avoid the reflection cost of resolving generic bounds
  at every request. The pom's `spring-web` dep is marked `optional` — pulled
  in only when the developer's service already needs it (which any REST
  service does).

  5 real-Postgres IT scenarios via `Tmf630JsonbSubResourceControllerIT`:
  first page returns 2 items with `totalElements=4`, second page returns
  remaining 2, single-item lookup, 404 for non-existent item, empty list
  for parent without children. Total JSONB module test count: 142.

- **`Tmf630JsonbWriteExecutor` — auto-splitting write hook** (Phase c.6, partial —
  full-replace + append; per-item PATCH modify/remove in a follow-up cut).
  Developer's POST/PATCH controllers now call `writeExecutor.saveWithSplits(domain)`
  with a full domain instance; the toolkit extracts every
  {@code @Tmf630JsonbSplitCollection}-annotated field, upserts the parent's
  payload (without those fields) via Postgres `INSERT ... ON CONFLICT (id) DO
  UPDATE`, and stores each split child as its own row — one atomic transaction
  via {@code @Transactional}.

  Write semantics for this first cut:
  - **Parent**: Postgres UPSERT on `id` — works for both POST-new and
    PATCH-full-doc (the TMF pattern where the client sends the merged document).
  - **Children**: full replace — {@code DELETE ... WHERE parent_id = ?} then
    {@code INSERT} each child with a positional `item_order`.
  - **Child id fallback**: if a child object has no `id` property, the executor
    fills in the item's positional index and injects it into the persisted JSON
    so subsequent reads round-trip.
  - **Ordering**: children processed AFTER the parent UPSERT so the FK on
    `parent_id` sees the parent row when child INSERTs fire.

  Also ships `appendChild(parentDomainType, parentId, childInstance)` — a
  JSON-Patch `add /items/-` optimization that INSERTs one child with
  {@code item_order = MAX + 1} without touching the parent row or existing
  children. Requires the child to carry an explicit `id`.

  Auto-wired via `Tmf630JsonbAutoConfiguration` alongside the other JSONB beans.

  4 new IT scenarios via `Tmf630JsonbSplitCollectionIT`: canonical round-trip
  (save then read back), re-save with fewer children (full-replace verified),
  auto-assigned child ids from positional index, `appendChild` at end of an
  existing collection. Total split-collection IT count now 9 (5 read + 4 write).
  Full JSONB module test count: 137.

- **`@Tmf630JsonbSplitCollection` annotation + read-merge** (Phases c.1 and c.4
  of V3 roadmap). First-class support for the productOrderItem-style pattern
  from `docs/JSONB_BACKEND_DESIGN.md` §3.4 — a domain-model collection field
  can be marked as "split-stored" and the toolkit persists it into a companion
  child table while presenting a merged JSON document to clients.

  What ships in this cut:

  **c.1** — annotation + metadata plumbing:
  - `@Tmf630JsonbSplitCollection` — placed on a `List<Child>` field of the
    domain model. Attributes: `childTable`, `childType`, `maxInlineItems`
    (default 100), plus optional `parentIdColumn` / `itemIdColumn` /
    `itemOrderColumn` / `payloadColumn` overrides.
  - `JsonbSplitCollectionMetadata` — immutable record capturing everything
    the toolkit needs to know about a split at query time.
  - `JsonbEntityMetadata` extended with `List<JsonbSplitCollectionMetadata>
    splitCollections` component. Populated automatically by
    `JsonbEntityMetadata.of(rowType)` — walks the domain type (and its
    superclasses) for `@Tmf630JsonbSplitCollection` fields.

  **c.4** — read merge:
  - `Tmf630JsonbFilterExecutor` fetches split-collection children per parent
    row and injects them into the parent's payload tree (via Jackson
    `ObjectNode.set`) before deserializing into the domain type. When the
    domain type has no splits, the code path is equivalent to the previous
    plain `readValue` — zero cost for the common case.
  - Child fetch: `SELECT payload FROM <childTable> WHERE parent_id = ?
    ORDER BY item_order LIMIT <maxInlineItems>` — one query per (parent,
    split-collection). Batched fetch across parents is a later optimization.
  - `ON DELETE CASCADE` on the child table's FK handles parent-delete
    propagation — no application-level cascade code needed. Verified in IT.

  What stays out of this cut (later c.x sub-milestones):
  - **c.2** — predicate splitter (filter across parent + child fields).
  - **c.3** — query planner (item-first vs parent-first SQL).
  - **c.5** — `Tmf630JsonbSubResourceController` base class for
    `GET /{parent}/{id}/{childRoute}` sub-endpoint.
  - **c.6** — auto-splitting persistence hook + PATCH-append/modify/delete
    optimization. Write-side today goes through the developer's own
    persistence code; the IT exercises this via direct JDBC insert.
  - **c.7** — SDWAN-scale parity ITs (large item counts, header emission).

  Test coverage: 6 unit tests on the metadata scanner + 5 real-Postgres IT
  scenarios via `Tmf630JsonbSplitCollectionIT` — canonical read merge
  (3 items, in-order), out-of-insertion-order children (verifies
  `ORDER BY item_order`), parent with zero children (yields empty list),
  multiple parents (each gets its own children), ON DELETE CASCADE.
  Total JSONB module test count now 133.

### Added (PostgreSQL-with-JSONB backend — v3.0.0 Phase (b), incremental)

- **JSONB sort aggregators + coercions** (Phase b.7 of V3 roadmap). Extends
  the correlated-sort translator to peel off outer wrappers before parsing the
  inner path — closes the Phase (b) sort story.

  Grammars supported (in addition to b.6's simple-rich and JsonPath forms):
  - **Aggregators**: `min(<path>)`, `max(<path>)`
  - **Coercions**: `num(<path-or-aggregator>)`, `str(<...>)`, `date(<...>)`
  - **Wildcards**: `hop[*].leaf` — required for aggregate-over-array patterns
    like `min(prices[*].value)`. Previously rejected by b.6 as out of scope.
  - **Combined**: `num(min(prices[*].value))` — one coercion wrapping one
    aggregator wrapping a path. Nested duplicates rejected.

  Emitted SQL shapes:
  - Without aggregator (existing b.6 shape): `((jsonb_path_query_first(payload,
    ?::jsonpath)) #>> '{}')[::cast]`
  - With aggregator (new in b.7): `(SELECT AGG((v #>> '{}')[::cast]) FROM
    jsonb_path_query(payload, ?::jsonpath) AS v)` — iterates every match of
    the path and applies the aggregate. `NULL` when no match.

  Coercion mapping: `num()` → `::numeric`, `str()` → text (no cast),
  `date()` → `::timestamptz`. Explicit coercion wins over the
  fieldTypeResolver-derived cast.

  New type: `JsonbSortExpression` record capturing `(aggregator, coercion,
  jsonPath)`. `JsonbCorrelatedSortTranslator.translate()` now returns this
  record instead of a bare String (breaking change from b.6 for internal
  callers only — no external usage yet).

  15 unit tests (was 12) + 2 new real-Postgres IT scenarios exercising
  `num(min(prices[*].value))` and `num(max(prices[*].value))` with values
  chosen so lexicographic ordering would differ from numeric — proves the
  cast actually reaches the SQL. Total JSONB module test count now 122.

- **`JsonbCorrelatedSortTranslator` + `JsonbSortBuilder` refactor for correlated
  sort** (Phase b.6 of V3 roadmap). Extends the JSONB sort story with
  correlated grammars — the canonical TMF "characteristics" pattern now works
  on JSONB payloads via Postgres's native `jsonb_path_query_first`.

  Handles two source grammars, both converging to the same target Postgres
  SQL/JSON path:
  - `SIMPLE_RICH` `hop[key=value].leaf` → `$.hop[*] ? (@.key == "value").leaf`
  - `JSONPATH` `$.hop[?(@.key == 'value')].leaf` → same target

  Rendered as:
  ```sql
  ((jsonb_path_query_first(payload, ?::jsonpath)) #>> '{}')::cast DIR [NULLS LAST]
  ```
  The `#>> '{}'` step strips JSON quoting from scalar results so the cast
  operates on raw text. The path expression is passed as a JDBC parameter, not
  inlined — no SQL injection risk from user sort input.

  `JsonbSortBuilder` refactored: `buildOrderByClause` now returns a
  `JsonbClause` (SQL + params) instead of a bare String. This lets sort params
  flow through the executor's param-binding order alongside where / paging
  params — WHERE first, ORDER BY second, LIMIT/OFFSET last.
  `Tmf630JsonbFilterExecutor` updated accordingly.

  Scope in b.6: single-hop correlated sort with a single equality predicate.
  Multi-hop chains, positional `[N]`, wildcards `[*]`, aggregators
  (`min()`/`max()`), and coercions (`num()`/`str()`/`date()`) rejected with
  clear messages. Aggregators + coercions land in b.7.

  Test coverage: 12 unit tests on `JsonbCorrelatedSortTranslator` +
  4 new tests on the refactored `JsonbSortBuilder` (simple-rich, JsonPath,
  mixed plain+correlated) + 2 end-to-end IT scenarios via
  `Tmf630JsonbFilterExecutorIT` proving the SQL/JSON path syntax is accepted
  by real Postgres 18 and produces the expected row ordering.

  Total JSONB module test count now 108 (88 unit + 12 IT + 8 others). Full
  reactor `mvn verify` clean.

- **`JsonbJsonPathTranslator` — Jayway JsonPath `filter=` → Postgres SQL/JSON
  path translator** (Phase b.3 of V3 roadmap). Bridges the toolkit's
  Jayway-flavour `filter=` grammar to Postgres SQL/JSON path expressions,
  wrapped in `jsonb_path_exists(payload, ?::jsonpath)` calls. Recognises
  three shapes per JSONB doc §5.2 / §5.4:
  - **Simple top-level filters**: `$[?(@.status == 'X')]` →
    `jsonb_path_exists(payload, '$ ? (@.status == "X")')`. Wrapper stripping
    handles `$[?(...)]`, `[?(...)]`, and `$.[?(...)]`. Single-quoted
    strings converted to double-quoted (Postgres SQL/JSON path requires
    double quotes), with embedded quote escaping.
  - **Array correlation**: `$[?(@.arr[?(@.name == 'X' && @.id == 'Y')])]`
    rewrites `@.arr[?(<inner>)]` to `@.arr[*] ? (<inner>)` — Postgres
    natively supports the nested-filter syntax. Composes recursively for
    multi-level `[?(...)]` nesting.
  - **`length()` equality** on collection fields: `$[?(@.arr.length() == N)]`
    is special-cased to `jsonb_array_length(payload->'arr') = N` (this
    doesn't fit the `jsonb_path_exists` shape). Rejects negative literals.

  Character-level translation with per-position state tracking for string
  literals and nested filters — no regex-based fragile matching for the
  structural parts.

  18 unit tests + 2 real-Postgres IT scenarios via
  `Tmf630JsonbFilterExecutorIT`. Auto-wired via
  `Tmf630JsonbAutoConfiguration` alongside the other JSONB beans.

  Deferred: `=~` regex inside filter (Postgres has `like_regex` but not
  first-class here yet), bare `[*]` wildcard as top-level projection,
  positional `[N]` in field paths inside a filter predicate (partially
  supported — depends on Postgres SQL/JSON path acceptance which varies by
  version).

- **`Tmf630JsonbFilterExecutor` — end-to-end query executor** (Phase b.5 of
  V3 roadmap). Composes the b.2 filter clause, b.4 sort fragment, and paging
  tail into a single `SELECT payload FROM <table> WHERE ... ORDER BY ...
  LIMIT ? OFFSET ?` query; runs it via Spring's `JdbcClient`; deserializes
  each result row's `payload` column into the domain model via `ObjectMapper`;
  runs a companion `COUNT(*)` for the total; returns a `PageImpl`. This is
  the runtime target the URL-parameter-to-`JsonbClause` bridge (later
  sub-milestone) will invoke.

  Auto-configured by `Tmf630JsonbAutoConfiguration` alongside all the b.1 /
  b.2 / b.4 beans (`JsonbEntityRegistry`, `JsonbPathExtractor`,
  `JsonbPredicateFactory`, `JsonbSortBuilder`, `JdbcClient`).

  **Deliberately framework-neutral — depends only on the JPA specification
  (`jakarta.persistence.*`), never on any specific implementation.** The
  auto-config's `afterName` ordering hint lists both Hibernate and
  EclipseLink JPA autoconfig class names; Spring Boot silently ignores names
  that aren't on the classpath, so services running on any JPA provider load
  the module cleanly. Zero `org.hibernate.*` imports in the main sources
  (confirmed via grep at commit time). Services declare the JSONB column
  mapping via whatever JPA provider they use — Hibernate's
  `@JdbcTypeCode(SqlTypes.JSON)`, EclipseLink's converter approach, etc.

  End-to-end IT (`Tmf630JsonbFilterExecutorIT`) against Testcontainers
  Postgres 18: 8 scenarios covering unfiltered listing, EQ filter, numeric
  GT with cast, IN, IS_NULL under MISSING_ONLY, ORDER BY DESC, paging, and
  the combined filter+sort+paging composition.

- **Two bug fixes in b.2's `JsonbPredicateFactory` and `JsonbPathExtractor`**
  discovered during b.5 end-to-end testing against real Postgres:
  - Cast operator precedence: Postgres's `::` binds tighter than `->>` /
    `#>>`, so `payload->>'x'::bigint` was trying to cast the literal string
    `'x'` to bigint. Fixed by parenthesising the extraction:
    `(payload->>'x')::bigint`. Affects EQ/NE/GT/GTE/LT/LTE/BETWEEN/IN/NIN
    on non-text types.
  - JDBC `?` conflict: Postgres's key-existence operator `?` clashed with
    JDBC's `?` parameter-placeholder syntax, causing `IS_NULL` (which uses
    the operator) to fail with `No value specified for parameter 1`. Fixed
    by using the `??` escape (Postgres JDBC driver unescapes to a single
    `?` on the wire). Affects IS_NULL / IS_NOT_NULL on top-level keys.
  Unit tests updated to match the corrected SQL shapes.

- **`JsonbSortBuilder` — sort and paging SQL fragments** (Phase b.4 of V3
  roadmap). Translates a `TmfSort` into a Postgres `ORDER BY` fragment
  against a JSONB payload column plus a `LIMIT ? OFFSET ?` pagination
  tail. Per §8.1 of `docs/JSONB_BACKEND_DESIGN.md`:
  - Plain dotted terms render as `(payload->>'field')::cast DIR [NULLS LAST]`
    where the cast is picked by `JsonbCast.forJavaType(...)` for the domain
    field's Java type.
  - `NULLS LAST` decoration is driven by the toolkit-wide
    `opentmf.tmf630.paging.nulls-last` property (Phase a.1). On Postgres the
    modifier is native SQL, so the semantic outcome and emitted text always
    agree — no dialect-based elision like Hibernate does for
    `Sort.Order.nullsLast()` on the JPA path.
  - Multi-term sorts join with commas.
  - SIMPLE_RICH and JSONPATH sort terms are rejected with a clear message
    pointing at the JsonPath-sort executor (b.6, deferred).
  - Paging via `LIMIT ? OFFSET ?` — Postgres-native, no cursor gymnastics.

  8 unit tests. Total JSONB module test count now 60. `mvn verify` clean.

- **`JsonbPredicateFactory` — 24-operator translation table** (Phase b.2 of
  V3 roadmap). Translates each `TmfOperator` value + field path + typed value
  into a `JsonbClause` (SQL fragment + JDBC params) targeting a Postgres
  JSONB payload column. Complete operator coverage per
  `docs/JSONB_BACKEND_DESIGN.md` §5:
  - `EQ` / `NE` — direct scalar comparison via `payload->>'field' = ?`
  - `EQI` / `NEI` — `LOWER()` wrap on both sides
  - `GT` / `GTE` / `LT` / `LTE` — type-aware cast per Java type
    (`::bigint` for integers, `::numeric` for decimals, `::timestamptz` for
    date-time, etc.)
  - `BETWEEN` — casts both bounds
  - `IN` / `NIN` — parameterised list with per-value cast
  - `LIKE` / `LIKEI` / `CONTAINS` / `CONTAINSI` / `STARTS_WITH*` /
    `ENDS_WITH*` — Postgres native `LIKE` / `ILIKE` (no `LOWER()` wrapping
    needed thanks to `ILIKE`)
  - `REGEX` / `REGEXI` — **Postgres native `~` / `~*` operators**, closing
    the JPA regex-as-`LIKE` gap #11 for JSONB-backed services
  - `IS_NULL` / `IS_NOT_NULL` — supports both `MISSING_ONLY` (default) and
    `NULLISH` semantics (§5.1); NULLISH widens to include explicit JSON
    `null` values on top-level keys; complement built as safe AND (Postgres's
    `?` operator is definite so no trilean-UNKNOWN issue)

  Supporting types:
  - `JsonbClause` — composable SQL fragment + params with `and()` / `or()` /
    `not()` combinators and `alwaysTrue()` / `alwaysFalse()` identities for
    short-circuit folding
  - `JsonbCast` — enum mapping Java types to Postgres cast expressions per §6
  - `JsonbPathExtractor` — produces `payload->>'x'` (single-level) or
    `payload#>>'{a,b,c}'` (nested) fragments; strict path-segment allowlist
    prevents SQL injection through the JSONB path regardless of upstream
    validation

  40 unit tests across all four new classes. Query execution (wiring into
  a Spring Data JPA fragment via `JdbcClient`) lands in b.5.

- **New module `tmf630-toolkit-jsonb`** (Phase b.1 of V3 roadmap — first cut,
  scaffold + entity detection). Ships the load-bearing infrastructure the
  subsequent sub-milestones (b.2 – b.7) hang off:
  - `@Tmf630JsonbBacked` annotation for opting individual row entities into
    JSONB-backed routing (per JSONB doc §0.1). Attributes: `domainType()`
    (the TMF resource POJO whose field names URL params resolve against) and
    `payloadField()` (default `"payload"`).
  - `JsonbEntityMetadata` value object capturing everything the toolkit needs
    to know about a JSONB-backed row entity at query time — row type, domain
    type, payload field name, and audit column descriptors.
  - `JsonbAuditColumns` reflection-scans row entities for standard Spring
    Data JPA auditing annotations (`@CreatedDate`, `@LastModifiedDate`,
    `@CreatedBy`, `@LastModifiedBy`) and JPA `@Version` — the toolkit does
    not prescribe column names, just the annotations (per JSONB doc §1.3).
  - `JsonbEntityRegistry` thread-safe lookup keyed by both row and domain
    types.
  - `Tmf630JsonbAutoConfiguration` scans the JPA metamodel at startup,
    registers every `@Tmf630JsonbBacked` entity, and logs a per-entity
    summary of the audit fields it found. Inert if no entity opts in —
    adding the module to the classpath doesn't affect any existing
    pure-JPA service.
  - `Tmf630JsonbConfigurationException` for validation failures at
    registration time (never surfaces on a request).

  What lands next (subsequent commits in this v3.0.0 cycle): `JsonbPredicateFactory`
  with 24-operator translation and type-aware casts (b.2), JsonPath filter
  integration via `jsonb_path_exists` (b.3), sort + paging (b.4), Fragment +
  `JdbcClient` integration + parity ITs vs Mongo (b.5), correlated sort (b.6),
  aggregators + coercions (b.7). See `docs/JSONB_BACKEND_DESIGN.md` and
  `docs/V3_ROADMAP.md` §3.

### Added (JPA gap closure — v3.0.0 Phase (a))

- **New module `tmf630-toolkit-jpa-correlated-sort`** (Phase a.4 of V3 roadmap,
  first cut). Adds `Tmf630JpaCorrelatedSortExecutor` — an entry-point bean that
  compiles `TmfSort` terms into a JPQL query executed via `EntityManager`, honoring
  correlated sub-queries for the simple-rich grammar. Auto-wired when the
  toolkit sees an `EntityManager` bean; developer usage mirrors the
  Mongo-aggregation module (`executor.findAll(rootType, predicate, tmfSort, pageable)`).

  Supported sort grammar in this first cut:
  - Plain dotted terms (`sort=name,-createdAt`) — rendered as standard
    `OrderSpecifier`s over the parent path.
  - Simple-rich single-hop `hopField[matchKey=matchValue].leafField`
    (e.g. `sort=characteristics[name=price].value`) — rendered as a
    correlated scalar sub-query via `JPAExpressions`:
    ```
    ORDER BY (SELECT alias.value FROM parent.characteristics alias
              WHERE alias.name = 'price') ASC|DESC
    ```
    Same-element semantics guaranteed by construction (single sub-query, single
    aliased subroot). Works only on `@OneToMany` / `@ManyToMany` /
    `@ElementCollection` associations.

  Explicit **rejection** with actionable messages for grammar that is out of
  scope for the JPA path (see V3_ROADMAP.md §2 for the scope decision):
  - JsonPath sort grammar (`sort=$.arr[?(...)].leaf`) — deferred; on JSONB
    services (Phase b) it maps natively via `jsonb_path_query_first`.
  - Positional `[N]` — not portable across JPA dialects without
    `@OrderColumn` assumptions the toolkit cannot make.
  - Wildcard `[*]` — same reason.
  - Aggregators `min()` / `max()` — deferred.
  - Coercions `num()` / `str()` / `date()` — dialect-specific SQL that
    doesn't compile portably.

  The `opentmf.tmf630.paging.nulls-last` property from Phase (a.1) is honored
  by the correlated-sort executor: when true, every emitted `OrderSpecifier` is
  decorated with `.nullsLast()`.

- **Array correlation in `filter=` JSONPath now works on JPA for JOIN-mapped
  collections** (Phase a.3 of V3 roadmap). Pre-3.0.0, a URL like
  `?filter=$[?(@.externalReference[?(@.name == 'X' && @.id == 'Y')])]` returned
  `400 Bad Request` on any JPA-rooted query (documented as
  *"Array correlation in jsonPath filter is supported only for document
  databases"*). Since 3.0.0, when the target collection field on the JPA entity
  is annotated with `@OneToMany`, `@ManyToMany`, or `@ElementCollection`, the
  toolkit emits a correlated `EXISTS` subquery via `com.querydsl.jpa.JPAExpressions`
  (reflectively loaded to keep `attribute-filtering-core` free of a compile-time
  querydsl-jpa dependency). Multi-condition inner filters get *same-element*
  semantics — `items[?(@.state == 'X' && @.sku == 'Y')]` compiles to a single
  `EXISTS (SELECT 1 FROM ... alias WHERE alias.state = ? AND alias.sku = ?)`
  rather than the cross-element `EXISTS(...state=?) AND EXISTS(...sku=?)` that
  QueryDSL's naive `.any()` produces. Collections NOT annotated with one of
  those three JPA relationship annotations (for example, a
  `@JdbcTypeCode(SqlTypes.JSON)`-mapped list stored as a JSON column) continue
  to return `400 Bad Request` with an actionable message naming the escape
  hatch — see [`docs/JPA_BACKEND_GAP_ANALYSIS.md`](./docs/JPA_BACKEND_GAP_ANALYSIS.md)
  §3.3. Nested `[?(...)]` inside `[?(...)]` composes recursively; each level
  gets its own uniquely-aliased subquery.

### Changed

- **`.regex` / `.regexi` on JPA entities rejected by default** (Phase a.2 of V3
  roadmap). Attribute-side `?field.regex=` / `?field.regexi=` and JSONPath
  `filter=$[?(@.field =~ /pattern/)]` targeting an entity annotated
  `@jakarta.persistence.Entity` (or the legacy `javax.persistence.Entity`) now
  return `400 Bad Request` at parse time rather than silently rendering as SQL
  `LIKE`. Rationale: querydsl-jpa's default `HQLTemplates` render `Ops.MATCHES` /
  `Ops.MATCHES_IC` as `LIKE`/`LOWER(x) LIKE LOWER(?)`, and Hibernate does not
  translate regex metacharacters (`^`, `$`, `.`, `*`, `?`, character classes)
  into their `LIKE` equivalents — so the same URL that produces a real regex on
  Mongo/JSONB backends silently matches by `LIKE` on JPA, with wrong-for-a-regex
  results (e.g. `^A` matches names literally starting with the caret character,
  not names starting with `A`). See
  [`docs/JPA_BACKEND_GAP_ANALYSIS.md`](./docs/JPA_BACKEND_GAP_ANALYSIS.md) §3.6
  for the full analysis. **Escape hatch (deprecated):** set
  `opentmf.tmf630.attribute-filtering.regex.allow-jpa-like-semantics=true` to
  preserve the pre-3.0.0 `LIKE`-based behavior. A one-time `WARN` log is
  emitted on first regex request when the compat flag is enabled. This flag is
  slated for removal in a future release; for real-regex semantics on
  Postgres, use the JSONB backend (native `~` / `~*` operators) shipping in
  Phase (b) of the same v3.0.0 release.

### Added

- **Nulls-last-regardless-of-direction property.** New opt-in property
  `opentmf.tmf630.paging.nulls-last` (default `false`, backward-compatible).
  When set to `true`, every plain sort order emitted by the toolkit is
  decorated with `Sort.Order.nullsLast()` (Spring Data's
  `NullHandling.NULLS_LAST`). The decoration flows through
  `TmfSortParser` → `TmfSort.toPlainSort(true)` and both pageable
  resolvers (plain `Pageable` and `TmfRichPageable`). Closes the
  cross-backend consistency gap where Mongo has offered
  nulls-last-regardless-of-direction since 2.1.1 (via the `_hasKey`
  companion in `Tmf630MongoCorrelatedSortExecutor`) but JPA inherited
  whatever the underlying database defaults to (Postgres/Oracle
  nulls-last in ASC, MySQL/H2 nulls-first in ASC). Backend rendering
  notes: on Postgres, Hibernate emits the SQL `NULLS LAST` modifier
  only when it differs from the dialect's inherent default (elided on
  ASC where nulls-last is already the default, emitted on DESC); the
  semantic outcome — null-valued rows appearing last in the result
  regardless of direction — holds either way. Non-native dialects
  (MySQL/H2/older SQL Server) fall back to Hibernate's `CASE WHEN
  x IS NULL` synthetic sort key; this has index-scan cost implications
  on large tables, which is why the property is opt-in and per-service.

## [2.1.5] - 2026-07-24

### Added

- **Defensive hardening — JSONPath filter parser recursion cap.** The
  `JsonPathFilterPredicateBuilder`'s recursive-descent parser is now bounded at 32
  levels of structural nesting, threaded across both within-Parser recursion (via
  parenthesised sub-expressions) and across-Parser recursion (nested array-match
  `[?(...)]` subfilters). Expressions that would previously have blown the JVM stack
  with a `StackOverflowError` (surfacing as a 500) now cleanly return `400 Bad Request`
  with the TMF `ErrorMessage` body. The 2048-character `json-path-filter.max-length`
  cap already bounded input size but not structural depth — a 2048-char string can
  pack hundreds of nested `((((...))))` parens.
- **Defensive hardening — FieldSelectionUtil cycle detection.** `resolveProperties`
  now threads a `Set<Class<?>>` of types currently on the recursion stack; when it
  would re-enter a type already being resolved (e.g. `Person.friend: Person`), it
  emits a scalar `FieldNode` placeholder instead of recursing again. Bounds walks on
  cyclic type graphs at any `depth` setting without dropping the referenced field
  from the response.
- **`FieldSelectionUtil` reflection-error split → 500.** The three
  `IllegalArgumentException` throws in `FieldSelectionUtil` (all reflection
  catastrophes — `Introspector.getBeanInfo` refuses a class, `PropertyDescriptor`
  can't be built for a record component, a getter throws in `invoke`) are now
  `TmfFieldSelectionInternalException` (a new `RuntimeException` subtype in
  `org.opentmf.query.commons.fieldselection`) and mapped to `500 Internal Server
  Error` by the new `Tmf630FieldSelectionExceptionHandler` (auto-wired via
  `Tmf630ExceptionHandlingAutoConfiguration`). Unknown `fields=` values in client
  requests continue to be silently skipped per TMF-630 Part 1 §4.3 — this handler is
  reserved for genuine server-side type-integrity failures, never bad user input.
- **TMF630 Part 1 §4.5 `Link` header for pagination navigation.** Paged
  responses (via `@Tmf630Response` on a `Page<>` return or via
  `Tmf630Util.tmfPage(Page)`) now emit
  `Link: <...offset=0...>; rel="first", <...>; rel="prev", <...>; rel="next",
  <...>; rel="last"` alongside the existing `X-Total-Count`, `X-Result-Count`,
  and `Content-Range` headers. `rel="prev"` is omitted on the first page and
  `rel="next"` is omitted on the last page; `first` and `last` are always
  present when the result set is non-empty. Unrelated query parameters
  (`status=`, `filter=`, `sort=`, etc.) are preserved in the emitted URIs so
  clients can navigate without reconstructing them. The helper is safe to
  call outside a request context (silent no-op).
- **TMF630 Part 1 §3.4 error body coverage for sort/paging parameter
  errors.** New `TmfPagingException` (extends `IllegalArgumentException` for
  backward compatibility) is thrown by `TmfSortParser`,
  `TmfPageableHandlerMethodArgumentResolver`, and
  `TmfRichPageableHandlerMethodArgumentResolver` for invalid `sort=`,
  `offset=`, or `limit=` values. A new `Tmf630PagingExceptionHandler`
  advice (auto-wired via `Tmf630ExceptionHandlingAutoConfiguration`) returns
  `400 Bad Request` with the same TMF `ErrorMessage` body shape as
  `Tmf630FilteringExceptionHandler` and `Tmf630RangeExceptionHandler`.
  Previously these errors fell through to Spring's default 400 translator
  and produced a non-TMF body, so a consumer trying to deserialize errors
  uniformly across `filter=`/`sort=`/`offset=`/`limit=` would fail on the
  sort/paging side.
- **TMF630 Part 1 §3.4 optional error fields.** `ErrorMessage` record
  gains `referenceError`, `@type`, and `@schemaLocation` — all optional,
  omitted from the JSON body when unset via `@JsonInclude(NON_NULL)`. The
  existing four-argument constructor is preserved. `Tmf630FilteringExceptionHandler`
  migrated from a `LinkedHashMap` body to the `ErrorMessage` record, so all
  four handlers (filtering, sort/paging, range, and any consumer using
  `ErrorMessage` directly) now produce byte-identical body shapes.
- **TMF630 Part 6 positional index `[N]` in `filter=` field paths (Mongo).**
  `filter=$[?(@.productOrderItem[2].state == 'completed')]` and multi-hop
  `@.a[0].b[1].c` now parse and execute on document backends, resolved as a
  dotted numeric path (`productOrderItem.2.state`) that MongoDB navigates
  natively. Out-of-range indices match nothing (Mongo-native), not an error.
  The allowlist is authored by JavaBean field name; `[N]` narrows the
  element, not the field, so an allowlist entry `externalReference.id`
  covers `externalReference[N].id` too. Positional index in `filter=` on
  JPA backends is rejected with a clear `400` — element-N indexing is not
  portable JPQL — mirroring the existing array-correlation guard.
  Symmetric with the `[N]` positional segment shipped in the sort grammar
  in 2.1.4; closes the filter-side gap.
- **TMF630 Part 6 `length()` function in `filter=` on collection fields
  (both backends).** `filter=$[?(@.tags.length() == 0)]` closes the
  "companion size-based predicate" gap the 2.1.4 CHANGELOG named for
  `isnull-semantics: NULLISH`, which deliberately excludes empty arrays on
  the plain find path. Both backends emit through the standard QueryDSL
  `Ops.COL_SIZE` fast path — `SIZE(coll) = N` on JPA, `{field: {$size: N}}`
  on Mongo — so no raw `$expr` emission or Spring Data serializer override
  is introduced. Scope is deliberately narrow: `== N` only on collection
  fields. Non-`==` comparators (`!=`, `>`, `>=`, `<`, `<=`) and non-collection
  leaves (strings, objects, scalars) are rejected at parse time with
  specific `400` messages, each naming an escape hatch — this keeps the URL
  grammar cross-backend-consistent (a URL that works on JPA and 400s on
  Mongo would be a bug factory) and defers the raw-emission architectural
  conversation until the JSONB backend forces it for all three backends
  together.

## [2.1.4] - 2026-07-06

### Added
- **TMF630 Part 1 §4.3 partial-representation identity rule: `id` and `href`
  are now always present, and `fields=none` is supported.** When a `fields=`
  selection is applied (via `@Tmf630Response`, `Tmf630Util.tmfPage`, or
  `FieldSelectionUtil` directly), the resource's `id` and `href` properties
  are included whether requested or not, per the spec's "id and href
  attributes are always present". `fields=none` selects no resource
  properties, so the response carries exactly the identity fields. Both apply
  only when the type exposes `id`/`href` as scalar properties — DTOs without
  them are unaffected, as are full representations (no `fields=` parameter).
  Note this is a deliberate behavior change for consumers that relied on
  partial representations omitting an unrequested `id`.
- **TMF630 Part 1 §4.4 URL-encoded operator literal forms.** The operator
  table's second spelling — the operator embedded in the parameter name,
  e.g. `?dateTime%3E2013-04-20` (decoded name `dateTime>2013-04-20`) — now
  maps onto the equivalent suffix operator: `>` → `.gt`, `>=` → `.gte`,
  `<` → `.lt`, `<=` → `.lte`, `==` → `.eq` (explicit: never value-list
  split), `=~` → `.regex` (gated by `regex.enabled`). Values may sit in the
  name remainder or in the value slot (`?field%3E=v`). The spec's ORING
  example (`?dateTime%3C2013-04-20;dateTime%3C2017-04-20`, one decoded name
  carrying two expressions) splits on `;` with the duplicate `<field><op>`
  prefix stripped and folds like repeated parameters. Keys are rewritten
  before parsing, so allowlists, limits, and conversion apply unchanged.
- **TMF630 Part 6 `=~` regex predicate in the JSONPath `filter=` grammar.**
  `?filter=$[?(@.status =~ /Resol.*/i)]` now parses: `/pattern/` maps to the
  existing REGEX predicate and `/pattern/i` to REGEXI, exactly the spec's
  literal form. Composes inside array-match correlation.
  Gated by the same `regex.enabled` (default `false`) and `regex.max-length`
  settings as the attribute-side operators; flags other than `i` are
  rejected (the spec's own table notes library variance — silently ignoring
  flags would change match semantics).
- **`depth` and `expand` are now reserved parameter names.** They are the
  TMF630 Part 2 Ch.3 dereferencing directives; the toolkit does not
  implement reference expansion (application-level data access), but no
  longer misreads a spec-compliant `?depth=2` as an attribute filter. The
  explicit-operator escape (`depth.eq=2`) keeps same-named entity fields
  filterable.
- **TMF630 Part 1 §4.4 explicit `;` ORing for implicit-eq attribute
  filters.** Both spec shapes are now supported: the value list
  `?attr=v1;v2` and the repeated-pair form `?attr=v1;attr=v2` (servlet
  containers deliver the whole `;`-tail inside the first value; the
  redundant `<sameKey>=` prefix is stripped per segment). Semicolons
  compose with the comma value list — `?attr=a,b;c` ORs all three — and
  splitting happens in a single pass so an escape intended for one
  separator is never consumed by the other. Same rules as the comma form:
  implicit-eq only (explicit operators keep literals), `\;` embeds a
  literal semicolon, per-element type conversion, elements count toward
  `max-values-per-key`/`max-clauses`. A segment prefixed with a
  *different* key (`?a=x;b=y`) stays a literal element — cross-attribute
  `;` pairs are out of scope. New setting
  `opentmf.tmf630.attribute-filtering.implicit-eq-semicolon-or` (default
  `true`, per spec) restores the previous literal behaviour when `false`.
  Note: containers URL-decode `%3B` before the resolver runs, so an
  encoded semicolon cannot be distinguished from a raw one — the escape
  hatches are `\;` and explicit operators.
- **Positional-index sort `[N]` in the JsonPath sort grammar.** TMF630
  Part 6 allows any JSON Path expression as a Sort-Field and defines
  0-based index access, so `?sort=$.arr[0].value` and the predicate+index
  shape `?sort=$.outer[?(@.id=='X')].sub[1].value` now parse and execute on
  `Tmf630MongoCorrelatedSortExecutor`. Semantics are LITERAL-POSITIONAL
  (`$arrayElemAt`), deliberately bypassing the min/max direction fold
  used for `[*]`/plain array paths; an out-of-bounds index yields a null
  sort key → nulls-last per the existing contract. Coercion and
  aggregator wrappers compose (`$.arr[0].num(value)` converts the picked
  element only; aggregator leaves map over just the picked element via
  `$slice`). The AST models this as an optional `index` on `ArrayHop`
  (source-compatible constructor retained), and the translator's only
  change is picking `$arrayElemAt` instead of `$first` where an index is
  present — predicate hops are byte-identical. The bare simple-rich
  spelling `arr[0].value` keeps its default-key meaning (`arr[id=0]`) for
  backward compatibility; positional requires the JsonPath form. A new
  `JSONPATH_INDEX` column in the cross-executor parity matrix pins
  filter+`[N]` row/total equivalence with the plain find path (the
  `$match` continues through the 2.1.4 `QueryMapper` pass).

- **TMF630 value-list (comma-OR) semantics for implicit-eq attribute
  filters.** `?attr=a,b` now matches `a` OR `b`, equivalent to the
  repeated-parameter form `?attr=a&attr=b` and to `?attr.in=a,b`. This
  completes the value-list support added for `.in`/`.nin`/`.between` in
  2.1.0 — the single-value branch previously converted the raw value as one
  literal, so `?attr=a,b` became `EQ("a,b")` and silently matched nothing.
  Splitting reuses the existing multi-value CSV parser (`\,` escapes a
  literal comma, blank segments are dropped), each element is
  type-converted individually (so `?num=1,2` works on numeric fields), and
  every element counts toward `max-values-per-key` and `max-clauses`
  exactly as in the multi-value branch. Mixed forms compose per
  `combine-repeated-values`: `?attr=a,b&attr=c` folds to `(a OR b) OR c`
  under `OR` and `(a OR b) AND c` under `AND`. Only the implicit spelling
  splits — every explicit single-value operator (`.eq`, `.ne`, `.like`,
  ...) keeps its raw value as one literal, which is the documented escape
  hatch for values that legitimately contain a comma. Reserved parameters
  (`fields`, `sort`, ...) are untouched. New setting
  `opentmf.tmf630.attribute-filtering.implicit-eq-csv-or` (default `true`,
  per spec) restores the previous literal behaviour when set to `false`.

- **New setting `opentmf.tmf630.attribute-filtering.isnull-semantics`
  (`MISSING_ONLY` \| `NULLISH`, default `MISSING_ONLY`).** TMF630 Part 1
  defines no null-test operator and Part 6's `[?(!@.field)]` glosses as
  *"items that do not have the property"* — exactly the `$exists:false`
  the toolkit emits by default, and the semantics MISSING_ONLY preserves
  unchanged. Downstream consumers whose data model treats a missing
  field, an explicit `null`, and an empty array as equivalent "no value"
  states can opt into `NULLISH`: `?attr.isnull=true` (and the `filter=`
  forms `!@.field` / `== null`) then also match documents where the
  field is explicitly `null`. The widening applies on Mongo
  `@Document` roots — Spring Data's `QueryMapper` post-processing pass
  strips size / typed-empty-list clauses from the OR, so empty-array
  matching on the plain find path requires a companion size-based
  predicate; on JPA `@Entity` roots the widening is skipped because
  SQL's `IS NULL` already captures the only "no value" state for
  scalars, and applying the `NOT IN (NULL)` complement would poison
  IS_NOT_NULL to zero rows via SQL trilean UNKNOWN. IS_NOT_NULL under
  NULLISH is the exact boolean complement of the widened IS_NULL
  (built as an AND of per-branch complements, never `NOT (...)`).

### Fixed
- **Mongo aggregation executor no longer returns an empty page when a
  filter targets a `@Field`-renamed path.** When a QueryDSL attribute
  filter referenced a field whose BSON name differs from its Java name —
  any `@Field("...")` rename, including sub-fields of an `@Id`
  composite-key type and `id` fields of embedded list elements stored as
  `_id` — AND the sort routed through `Tmf630MongoCorrelatedSortExecutor`,
  the request returned zero rows and `total=0` while the same filter on the
  plain `repository.findAll` path matched correctly. Root cause: dotted
  Java paths arrive in the predicate as a single path element, so
  `NoRefDocumentSerializer` could not resolve them per-segment and emitted
  the Java name verbatim into a raw `$match` stage that Spring Data's
  `QueryMapper` never remaps (the stage is added as a raw aggregation
  lambda). The executor now runs the serialized predicate through the same
  `QueryMapper` (built from `mongoTemplate.getConverter()`) that the plain
  find path uses, against the target entity's own mapping metadata — fully
  generic, no name special-casing. The `$match + $count` total pipeline
  shares the same stage list, so data page and total are fixed together. A
  cross-executor parity IT (5 filters × 4 sorts against an `@Id`
  composite-key fixture) pins executor results to `repository.findAll`
  equivalence.

## [2.1.3] - 2026-06-09

### Fixed
- **JSONPath `?sort=` now accepts double-quoted predicate literals, matching
  the filter parser.** The sort grammar's three quote-aware scanners
  (`JsonPathSortParser.readLiteral`, `stripWildcards`, and
  `outerCallSpansEntireExpression`) hard-coded `'` as the only string-literal
  delimiter and treated `"` as an unexpected character — so the identical
  predicate `@.id == "X"` was valid in `?filter=` (after the 2.1.3 filter
  fixes) but rejected with HTTP 400 in `?sort=`. The scanners now treat
  `"` as an equivalent delimiter and use the opening quote char as the close
  sentinel, so `'X"` does not terminate at the `"` (and vice versa). This is
  purely additive — single-quoted inputs are unaffected — and aligns the
  toolkit with canonical JSONPath (Jayway). The same change carries through
  to the wildcard-stripping pass (`[*]` inside `"..."` is preserved as a
  literal, just as it already was inside `'...'`) and the outer-wrap paren
  counter (parens inside `"..."` are excluded from the depth count).
- **`?name.regexi=` no longer returns HTTP 500 on MongoDB backends.**
  `PredicateFactory.regexIgnoreCase` built the predicate as
  `root.getString(field).lower().matches(pattern.toLowerCase())`, which emits
  a standalone `Ops.LOWER` call. The QueryDSL Mongo serializer
  (`MongodbDocumentSerializer`) does not implement `LOWER` and threw
  `UnsupportedOperationException: Illegal operation lower(...)` at query
  execution. The fix routes through `Ops.MATCHES_IC` directly via
  `Expressions.predicate(Ops.MATCHES_IC, field, constant)` — the Mongo
  serializer translates that op to a `$regex` query with `$options:"i"`, and
  JPA serializers translate it idiomatically too. The other case-insensitive
  operators (`eqi` / `nei` / `likei` / `containsi` / `startswithi` /
  `endswithi`) were never affected — they already used QueryDSL's
  `equalsIgnoreCase` / `likeIgnoreCase` / etc. builders, which emit
  `*_IC` ops the Mongo serializer recognises. A roundtrip test now pins all
  seven case-insensitive operators as Mongo-serializable.
- **`num()` / `str()` / `date()` over a multi-value array intermediate now
  converts each element BEFORE reducing, matching documented semantics.**
  When a coercion wraps a leaf path that crosses a collection-typed
  intermediate (e.g. `$.arr[?].sub.num(value)` where `sub` is a list of
  string-stored numerics like `["105.34", "12.2", "4.31"]`), the 2.1.2/2.1.3
  shape was `$convert($min(array))` — it took the lex-extreme element first
  and then converted, giving 105.34 instead of the documented numeric min
  4.31. The new shape is `$min/$max of $map(input, "$$e", $convert($$e))` —
  every element is coerced first, then the converted values are reduced
  direction-aware. The naked-hop AST shape that earlier turned
  `arr[id=X].sub.num(value)` into hops=[(arr, id==X), (sub, AlwaysTrue)] +
  Coercion(NUM, FieldRef("value")) is suppressed when the leaf chain is
  pure Coercion — pre-function dotted segments are now kept as part of the
  FieldRef path so the new translator branch applies uniformly to both
  grammar forms. Aggregator-containing leaves (`min(value)`, `max(value)`,
  `num(min(value))`) still promote pre-function segments to naked hops as
  before, because the aggregator's `$map` needs to iterate the right array.
  Single-element inner arrays are unaffected.
- **JSONPath `?filter=` now tolerates a trailing projection suffix on the
  sub-array shorthand form.** DPC-style consumers construct filter URLs by
  reusing their sort-URL templates, leaving a trailing projection suffix
  like `.productSpecCharacteristicValue[*].value` after the filter's
  `[?(...)]`. The projection has no semantic effect on the matched row set
  — that's fully determined by the predicate — so 2.1.3 strips the suffix
  in `JsonPathFilterPredicateBuilder.trySubArrayShorthand` and proceeds
  with the standard rewrite to `@.<arrayPath>[?(...)]`. Stripping happens
  only when the suffix is a pure dotted path (after `stripWildcards`
  removes `[*]`); a suffix containing nested `[?(...)]` predicates,
  bracket index access (`[0]`, `[0:5]`), or non-identifier characters is
  still rejected with the standard "must be a filter expression" error
  so the caller learns to rewrite rather than silently losing a nested
  filter. The double-quoted predicate literal claim in the same report
  (`@.id == "X"` vs `@.id == 'X'`) was already supported in 2.1.2 — the
  tokenizer accepts both — and a regression test pinning the behaviour
  inside the sub-array shorthand form is added.
- **Restored MongoDB's native array-key sort semantics broken by 2.1.2.** The
  2.1.2 parallel-arrays fix wrapped every leaf whose path crosses a
  collection-typed intermediate in `$arrayElemAt: [path, 0]` to keep
  `_sortKeyN` scalar. That kept the multi-key `$sort` working, but it
  silently switched ordering from MongoDB's pre-2.1.2 behaviour (the
  array-valued sort key was reduced to its minimum element for ASC and its
  maximum element for DESC implicitly by `$sort`) to "first matching element
  regardless of direction." Downstream consumers who relied on the
  min/max-by-direction semantics had to work around the change. The 2.1.3
  fix replaces `$arrayElemAt: [path, 0]` with `{$min: path}` for ASC terms
  and `{$max: path}` for DESC terms — both fold the auto-projected array to
  a scalar (so the parallel-arrays fix is fully preserved) AND restore the
  pre-2.1.2 ordering. Direction is plumbed from
  `Tmf630MongoCorrelatedSortExecutor` (which already inspects
  `term.direction()`) down through `AggregationKeyTranslator.translate` via
  a new `leafArrayReducerOp` parameter (constants `MIN_REDUCER` / `MAX_REDUCER`
  on the translator). The same reducer applies to `PLAIN` sort terms via
  `plainSortKeyExpression` and to coercion-wrapped leaves
  (`num(arr[X].sub.value)` etc.) for consistency. Intermediate hop selection
  — the `$first` of the predicate-filtered array — is unchanged: only the
  final leaf reduction differs.

### Added
- **JSONPath sort terms now accept coercion (`num()` / `str()` / `date()`) and
  aggregator (`min()` / `max()`) wrappers**, matching the SimpleRich grammar
  byte-for-byte. Two forms are accepted and produce equivalent translations:
  a leaf-level call (e.g.
  `?sort=$.characteristic[?(@.name=='price')].num(value)`) and an outer wrap
  enclosing the entire expression (e.g.
  `?sort=num($.characteristic[?(@.name=='price')].value)`). Pre-function
  dotted segments are promoted to naked array hops with `AlwaysTruePredicate`,
  exactly as SimpleRich does, so the existing translator handles both grammars
  uniformly. Behaviour for plain dotted leaves (no function call) is unchanged
  — the entire trailing path stays a single `FieldRef` and Mongo's
  expression-context auto-traversal continues to handle object intermediates
  naturally. The 2.1.2 parallel-arrays fix continues to apply: coerced leaves
  whose paths cross collection intermediates are still wrapped in
  `$arrayElemAt: [..., 0]` so multi-key `$sort` stays scalar.

### Why
- Downstream consumers (notably DNext, an internal TMF implementation suite)
  store `Characteristic.value` as `String` even when its `valueType` is
  `"number"`, so a bare sort against price-like characteristics ordered the
  values alphabetically: `"105.34" < "12.2" < "4.31"` instead of the expected
  numeric order. SimpleRich already exposes `num(value)`; the JSONPath
  grammar did not, forcing callers to switch dialects mid-application. The
  two grammars now compose identically and the choice is purely stylistic.

### Not changed
- **JSONPath filter coercion is deliberately not added.** The filter pipeline
  compiles a QueryDSL `Predicate` that is shared between Hibernate (JPA) and
  querydsl-mongodb backends. Hibernate can express `cast(value as decimal)`
  via `Expressions.numberTemplate`, but the Mongo find-language has no
  equivalent — supporting filter coercion on Mongo would require either
  bypassing querydsl-mongodb for some terms (carrying parallel predicate
  worlds), encoding `$expr`/`$toDouble` via a custom serializer, or accepting
  backend-asymmetric behaviour. Each option leaks backend awareness into the
  filter contract, defeats indexes, and locks the URL grammar into a
  workaround for an upstream schema choice. The sort path's `num()` wrapper
  remains the supported affordance for numeric ordering of string-typed
  characteristic values.

## [2.1.2] - 2026-06-03

### Fixed
- **Multi-term Mongo correlated sort no longer fails with "parallel arrays".**
  When `?sort=` carried two or more correlated terms whose leaf paths each
  descended into a collection-typed intermediate (e.g.
  `?sort=arr[id=A].sub.value,arr[id=B].sub.value` where `sub` is a list),
  the executor emitted two synthetic `_sortKeyN` fields whose values
  auto-projected to arrays under Mongo's expression-context path traversal.
  Mongo's `$sort` rejected the multi-key sort document with
  `cannot sort with keys that are parallel arrays` (BadValue, code 2),
  surfacing as `500 Internal Server Error`. A single term worked because
  Mongo internally reduces one array sort key, but the second array key
  triggered the error. `AggregationKeyTranslator` now wraps the per-element
  leaf in `$arrayElemAt: [..., 0]` whenever
  `MongoFieldResolver.hasArrayIntermediate` flags a collection-typed segment,
  so each synthetic sort key stays scalar. The same reduction is applied to
  `PLAIN` terms in `Tmf630MongoCorrelatedSortExecutor` for symmetry.
  Behaviour for single-term sort on a non-array-intermediate leaf is
  unchanged; tests covering plain dotted leaves, aggregator (`min()` /
  `max()`) reducers, and coercion (`num()` / `str()` / `date()`) continue
  to pass without modification.

## [2.1.1] - 2026-05-16

### Fixed
- **Mongo correlated-sort executor now places rows with null / missing sort
  keys last regardless of direction.** Previously, the executor delegated
  null-position semantics to Mongo's default `$sort`, which uses BSON natural
  order — rows with a null sort key landed *first* in ASC and *last* in DESC.
  Paginated consumers issuing `?sort=field&limit=N` would see a first page
  populated with rows missing the sort field, which rarely matches REST API
  conventions. `Tmf630MongoCorrelatedSortExecutor` now derives a paired
  `_hasKey` boolean for every sort term (PLAIN, JSONPATH, and SIMPLE_RICH) in
  a follow-up `$addFields` stage and prepends it ascending in the `$sort`
  document, so present-keyed rows always come before missing-keyed ones. The
  guard expression uses `$ifNull` so that Mongo's MISSING (absent field) and
  explicit `null` collapse to the same bucket. Affects the correlated grammar
  (e.g. `?sort=arr[id=X].leaf` against rows where the predicate matches no
  element) and plain top-level sort (e.g. `?sort=description` against rows
  that omit the field). The two `$addFields` and trailing `$project` are
  transparent to callers — synthetic keys never appear in the response.

### Notes
- The JPA backend continues to inherit the underlying database's
  null-position default (PostgreSQL / Oracle: nulls last in ASC; MySQL /
  H2 / SQL Server: nulls first in ASC). Bringing JPA into parity with
  Mongo is deferred to a later release alongside JPA correlated-sort
  support.

## [2.1.0] - 2026-05-11

### Added
- **Comma-separated value lists are now accepted for the multi-value
  attribute-filter operators `.in`, `.nin`, and `.between`.** TMF630 §4.4
  allows clients to OR-fold values either via repeated query parameters
  (`?status.in=A&status.in=B`) or via a comma-separated list
  (`?status.in=A,B`). The toolkit previously treated the comma form as a
  single literal `"A,B"` and matched nothing. The resolver now expands each
  raw value on unescaped commas, dropping empty components and honouring
  `\,` as a literal-comma escape. The expanded total is re-checked against
  `predicate.limits.max-values-per-key`. Mixing the two forms in a single
  request (e.g. `?status.in=A,B&status.in=C`) is supported and yields
  `["A", "B", "C"]`.
- **JSON Path filter grammar now supports the unary negation form
  `[?(!@.field)]`.** TMF630 Part 6 (Jayway parity) treats `!@.field` as a
  filter that selects rows where the named field is missing or null. The
  toolkit's parser previously rejected the `!` token outright with
  `400 Bad Request "Unsupported token"`. Negation is translated to the
  toolkit's existing `IS_NULL` predicate (i.e. matches `null` and missing
  fields). Negation of the array-match subform — e.g.
  `[?(!@.externalReference[?(@.id == 'X')])]` — remains unsupported and is
  rejected with a clear error message.
- **Simple-rich correlated sort now accepts the outer coercion wrapper form
  `num(arr[id=X].leaf)` / `str(...)` / `date(...)`.** TMF630 §4.7 permits the
  coercion function to sit either at the leaf segment (the previously
  supported `arr[id=X].num(leaf)` form) or wrap the entire sort term. The
  `SimpleRichSortParser` previously rejected the outer form with
  `must contain at least one [...] hop`. Both forms now parse and produce
  equivalent sort orderings on `Tmf630MongoCorrelatedSortExecutor`.
  Outer wrappers compose recursively, so e.g. `num(str(arr[X].leaf))` is
  accepted. The aggregation translator detects when a coerced leaf path
  crosses a collection-typed intermediate and wraps the path in
  `$arrayElemAt: [..., 0]` before `$convert` — without that projection,
  Mongo's expression-context path traversal returns an array of values
  that silently collapses to `null` inside `$convert` and breaks the sort.
- **New setting `opentmf.tmf630.attribute-filtering.on-unknown-json-path-field`
  (default `IGNORE`).** TMF630 Part 6 specifies that an unmatched JSON Path
  inside `?filter=` is an empty result, not a validation error. The previous
  unified `on-unknown-field` setting (default `REJECT`) — which is the right
  default for attribute filtering, where unknown keys are usually client typos
  — also gated the JSON Path filter, causing valid `?filter=$[?(@.optionalField
  == 'X')]` requests to return `400 Bad Request "Unknown field path"` whenever
  the field wasn't in the entity's allowlist or class. The two policies are
  now independent: `on-unknown-field` continues to default to `REJECT` for
  attribute filtering, while `on-unknown-json-path-field` defaults to `IGNORE`
  for JSON Path filters (returning `200 OK` with an empty page, per spec).
  The setting also covers the array-correlation subform — e.g.
  `[?(@.unknownArray[?(@.id == 'X')])]` no longer 400s under the default
  policy. Existing consumers that depend on the strict behaviour can opt back
  in by setting the property explicitly to `REJECT`.

## [2.0.2] - 2026-05-06

### Fixed
- **`Tmf630MongoAggregationAutoConfiguration` no longer breaks consumers that
  pull the toolkit onto the classpath without a configured `MongoTemplate`
  bean.** The autoconfiguration previously activated on
  `@ConditionalOnClass(MongoTemplate.class)` alone, which would attempt to
  wire `Tmf630MongoCorrelatedSortExecutor` even in JPA-only or test contexts
  where no Mongo bean exists, failing application startup. The autoconfig
  now also requires `@ConditionalOnBean(MongoTemplate.class)` and is ordered
  after Spring Boot's `DataMongoAutoConfiguration` so the bean condition is
  evaluated against a fully-populated context.
- **Combining `?filter=<jsonPath>` with a correlated `?sort=` no longer
  silently returns an empty page.** When a request routed through
  `Tmf630MongoCorrelatedSortExecutor` (correlated sort term) and the filter
  predicate referenced a property that Spring Data Mongo auto-promotes —
  most notably any nested `id` field, which is stored as `_id` — the
  executor's predicate serializer emitted the raw Java field name in the
  generated `$match` stage. The plain `find()` path applied Spring Data's
  field-name mapping and matched real documents; the aggregation path did
  not, and matched zero documents. The executor's `NoRefDocumentSerializer`
  now consults the active `MongoMappingContext` and translates each path
  segment through `MongoPersistentProperty#getFieldName()`, applying the
  same translation Spring Data applies on the `find()` path (`id` →
  `_id`, plus any `@Field("…")` overrides). Filter and correlated sort now
  see the same `$match` document regardless of which code path serializes
  it.

## [2.0.1] - 2026-05-05

### Changed
- **Spring Boot baseline upgraded from 4.0.4 to 4.0.6.** Picked up via the
  Spring Boot BOM. No source-level changes required in the toolkit; the
  upgrade flows through to consuming projects' transitive dependency
  versions.

### Added
- **Correlated sort for MongoDB-backed services.** A new opt-in module
  `tmf630-toolkit-mongo-aggregation` adds support for sorting by values
  taken from a *specific element* of an embedded array — the canonical
  TMF "characteristics" pattern. Two equivalent sort grammars are
  accepted on the wire:
  - **JsonPath**, e.g. `?sort=$.characteristic[?(@.name == 'price')].value`.
    Rich predicates with `&&`, `||`, comparison operators, multi-level
    nesting. Compatible with canonical JsonPath syntax — `[*]` is
    accepted as a transparent projection sigil so URLs remain
    interoperable with external JsonPath tooling.
  - **Simple-rich**, e.g. `?sort=characteristic[name=price].value`.
    Equality only, bare-value default-key shorthand `arr[X]`,
    aggregator functions `.min(field)` / `.max(field)`, and
    type-coercion wrappers `.str(...)` / `.num(...)` / `.date(...)` for
    sorting across mixed-type fields.
  Plain comma-separated sort terms (`?sort=-createdOn,+id`) keep their
  existing `find()` path with no behavior change. Correlated terms route
  to a Mongo `Aggregation` pipeline.
- **`TmfRichPageable` and `TmfSort` controller parameter types** in
  `tmf630-toolkit-paging-sorting-core` for opt-in controllers that want
  to accept correlated sort terms. `TmfRichPageable` extends Spring Data
  `Pageable` and additionally exposes `tmfSort()` carrying both plain
  and correlated terms — recommended for two-parameter
  `(Predicate, TmfRichPageable)` controllers that match the standard
  Spring Data shape. `TmfSort` alone is also exposed for
  three-parameter `(Predicate, TmfSort, Pageable)` controllers. The
  existing Spring Data `Sort` and plain `Pageable` parameter types are
  unchanged — plain-only controllers keep working as-is and continue
  to 400 on correlated terms. A one-line
  `if (pageable.tmfSort().requiresAggregation())` (or
  `sort.requiresAggregation()` in the three-param form) branch in the
  controller selects between the existing `find()` path and the new
  aggregation executor. Works seamlessly with `@Tmf630Response` for
  full TMF630 response handling (`Content-Range`, `X-Total-Count`,
  `X-Result-Count`, `200`/`206`/`416` status, `fields=` selection).
- **Auto-configuration** for `Tmf630MongoCorrelatedSortExecutor` —
  registered as a Spring `@Bean` automatically when `MongoTemplate` is
  on the classpath. New configuration property
  `opentmf.tmf630.mongo-aggregation.simple-rich.default-key` (default
  `id`) controls the key inferred by simple-rich's bare-value bracket
  shorthand for projects whose convention uses `name`, `code`, etc.
- **Field-name resolution that respects each consumer's entity model.**
  The toolkit consults Spring Data Mongo's `MappingMongoConverter` at
  query-translation time and rewrites every Java field path to the
  matching BSON name — including `@Field` overrides, custom
  `FieldNamingStrategy`, and Spring Data's default `id → _id`
  auto-promotion on nested classes. Predicates referencing `@.id == 'X'`
  / `[id=X]` work whether the underlying BSON stores the field as `id`
  or `_id`, with no `@Field("id")` annotation required anywhere in the
  consumer's model.
- **TMF630 `$.`-less JsonPath shorthand accepted in both `filter=` and
  `?sort=`.** Per the TMF630 recommendation, the leading `$.` may be
  omitted for simplicity. The toolkit now accepts all three of these
  forms equivalently:
  - **Filter**: `?filter=$[?(@.status == 'Pending')]` (canonical
    wrapper), `?filter=[?(@.status == 'Pending')]` (bare wrapper),
    and `?filter=statusChange[?(@.status == 'Pending')]` (sub-array
    shorthand — rewritten internally to the canonical correlated
    form `$[?(@.statusChange[?(@.status == 'Pending')])]`).
  - **Sort**: `?sort=$.arr[?(@.id == 'X')].value` and
    `?sort=arr[?(@.id == 'X')].value` parse to the same SortPath. The
    classifier recognises any term containing `[?(...)]` or `[*]` as
    JsonPath, even without the prefix.
- Comprehensive design note at
  [`docs/correlated-sort.md`](./docs/correlated-sort.md) — URL grammar
  for both forms, semantics (null-sort behavior, tie-breaking, runtime
  requirements), capability matrices, the consumer controller pattern,
  and the entity-mapping gotchas that bite hand-written or generated
  TMF models.

### Notes
- **MongoDB 4.0+** is required at runtime for the new aggregation path
  (uses `$convert ... onError` for safe type coercion). The existing
  `find()` path used by plain sorts is unaffected and works on whatever
  MongoDB versions the toolkit already supported.
- `tmf630-toolkit-mongo-aggregation` is **not** bundled into
  `tmf630-toolkit-all`. Consumers explicitly add the dependency when
  they want correlated sort. JPA-only and other non-Mongo services pay
  no Mongo dependency cost.

## [2.0.0] - 2026-03-26

### Changed
- **Spring Boot 4.0.4** baseline (was 3.5.x). This is a major upgrade that requires consuming projects to use Spring Boot 4.x.
- **Jackson 3** (`tools.jackson`) is now the default JSON stack. Spring Boot 4 auto-configures `JsonMapper` instead of the Jackson 2 `ObjectMapper`.
- **Jayway JsonPath 3.0.0** (`com.jayway.jsonpath:json-path:3.0.0`), aligned with Jackson 3. Correlated multi-field matching in nested arrays uses the nested `[?(...)]` filter form (translated to `$elemMatch` on Mongo).
- **Testcontainers 2.0.4** (managed by Boot 4 BOM). Artifact IDs now use the `testcontainers-` prefix (e.g. `testcontainers-postgresql`, `testcontainers-mongodb`).
- **QueryDSL 5.1.0** (`com.querydsl`) with `jakarta` classifier — unchanged group/artifact, version now referenced via `${querydsl.version}` property.
- Deprecated `spring-boot-starter-web` replaced with `spring-boot-starter-webmvc`.
- `attribute-filtering-core` now depends on `spring-web` instead of `spring-webmvc`; redundant `spring-core` and `spring-context` compile-scope dependencies removed (both are transitive). `spring-context` is retained as test-scoped. `spring-webmvc` is now declared explicitly in `attribute-filtering-autoconfigure` where it is directly used.
- MongoDB connection properties moved from `spring.data.mongodb.*` to `spring.mongodb.*` (Spring Boot 4 change).
- Spring Boot 4 package reorganization: `AutoConfigureMockMvc` moved to `org.springframework.boot.webmvc.test.autoconfigure`, `WebMvcAutoConfiguration` moved to `org.springframework.boot.webmvc.autoconfigure`.

### Added
- Maven Enforcer plugin now requires **Java 17** (`<requireJavaVersion>[17,)</requireJavaVersion>`).
- Comprehensive JsonPath filter guide in README with Jayway 3.x syntax examples, including correlated multi-field matching in nested arrays using the nested `[?(...)]` form.

### Tests
- Integration test fixtures moved to isolated subpackages (`it.mongo`, `it.jpa`, `it.sql`) to prevent cross-context bean conflicts in Spring Boot 4.
- Each IT's `@SpringBootApplication` now uses `scanBasePackageClasses` and `exclude` to precisely control auto-configuration loading.
- QueryDSL APT compiler plugin configuration consolidated to a single top-level `<configuration>` block (removes duplicate `testCompile` execution).
- External test dataset copied to `src/test/resources/fixtures/` for CI portability.

## [1.0.7] - 2026-03-20

### Changed
- Parent POM: `spring-boot.version` (imported BOM) bumped to `3.5.12`.
- `tmf630ResolverOrderingPostProcessor` no longer eagerly injects `Tmf630PredicateArgumentResolver`.
  - The `BeanPostProcessor` now accepts `ObjectProvider<Tmf630PredicateArgumentResolver>` and lazily resolves the bean inside `postProcessAfterInitialization`. This eliminates the "not eligible for getting processed by all BeanPostProcessors" warnings for all library beans (`OperatorRegistry`, `ParamKeyParser`, `ValueConverter`, `FieldPathResolver`, `PredicateFactory`, `JsonPathFilterPredicateBuilder`, `FieldAllowlistProvider`, `Tmf630FilteringExceptionHandler`).

### Fixed
- `TmfFilteringException` now propagates directly from `Tmf630PredicateArgumentResolver` instead of being wrapped in `ResponseStatusException`.
  - **Root cause of 500 in consuming services**: Spring's `ResponseStatusException` wrapping was being intercepted by consuming applications that had a catch-all `@ExceptionHandler(Exception.class)`, which returned a generic `500 Internal Server Error` to the client.
  - **Solution**: A new `Tmf630FilteringExceptionHandler` (`@RestControllerAdvice` at `@Order(Ordered.HIGHEST_PRECEDENCE)`) is auto-configured as part of the attribute-filtering feature. It catches `TmfFilteringException` before any catch-all handler in the consuming application and returns a structured `400 Bad Request` response:
    ```json
    {
      "code": "400",
      "status": "Bad Request",
      "reason": "Invalid filter parameter.",
      "message": "Field \"createdOn\" (Instant) could not be parsed from value \"2025-01-01\". Expected format: yyyy-MM-dd'T'HH:mm:ssX (ISO-8601 UTC), example: 1990-06-15T11:30:00Z"
    }
    ```
  - The `@Order(HIGHEST_PRECEDENCE)` annotation ensures the library handler wins over any consuming service's `@ExceptionHandler(Exception.class)`. The handler only intercepts `TmfFilteringException` and leaves all other exception types to the consuming service's own handlers.
- `ValueConverter` now returns `400 Bad Request` with a descriptive error message when a query parameter value cannot be parsed for `LocalDate`, `LocalTime`, `LocalDateTime`, `OffsetDateTime`, `ZonedDateTime`, and `Instant` fields.
  - Previously, conversion failures produced either a generic `500 Internal Server Error` or an unhelpful `400` message such as `"Failed to convert value 'blabla' to LocalDate"`.
  - The new message includes the field name, the Java type, the expected ISO-8601 format, and a concrete example:
    ```
    Field "birthdate" (LocalDate) could not be parsed from value "15/06/1990".
    Expected format: yyyy-MM-dd, example: 1990-06-15
    ```
  - Enum conversion errors now follow the same pattern, naming the field and the enum type.
  - The field name is now propagated from all three call sites (`Tmf630PredicateArgumentResolver` single-value, multi-value, and `JsonPathFilterPredicateBuilder`).

### Added
- `Tmf630FilteringExceptionHandler` — a new `@RestControllerAdvice` at `@Order(Ordered.HIGHEST_PRECEDENCE)` that handles `TmfFilteringException` and returns a structured `400` response. Auto-configured via `Tmf630AttributeFilteringAutoConfiguration` with `@ConditionalOnMissingBean`, so it can be replaced by a custom bean if needed.
- `ValueConverter.TYPE_FORMAT_HINTS` — a static `Map<Class<?>, FormatHint>` that maps known `java.time` types to their expected format string and a concrete example value. Public to allow introspection and extension.
- `ValueConverter.convert(String rawValue, Class<?> targetType, String fieldName)` overload — produces richer error messages when the field name is known at the call site. The original two-argument overload delegates to this with `fieldName = null`.

### Docs
- New README section **6) Date and datetime field formats** documenting:
  - Accepted ISO-8601 formats for all six supported `java.time` types with example query strings.
  - Clarification that `@DateTimeFormat` annotations on entity fields are **not** respected (conversion is type-based).
  - How to override the `ValueConverter` bean to accept a custom format or to share the application's own `ConversionService`.
- Renumbered developer handbook sections 7–9 to 8–10 to accommodate the new section 6.

### Tests
- 2 new IT tests in `Tmf630PredicateArgumentResolverIT`:
  - `filteringExceptionHandlerReturns400WithStructuredBodyEvenWhenAppHasCatchAllHandler` — verifies that our handler at `HIGHEST_PRECEDENCE` wins over a `@ExceptionHandler(Exception.class)` defined in the same application context.
  - `filteringExceptionBodyContainsFieldNameAndFormatHintForTemporalType` — verifies the field name and ISO format hint appear in the response body for a temporal-type parse failure.
- 2 new unit tests in `Tmf630FilteringExceptionHandlerTest` covering the response status, body structure, and message content.
- Updated 6 unit tests in `Tmf630PredicateArgumentResolverTest` to assert `TmfFilteringException` instead of `ResponseStatusException`.
- `Tmf630ResolverOrderingPostProcessorTest` updated to supply `ObjectProvider<Tmf630PredicateArgumentResolver>` (anonymous provider) to match the auto-configuration signature.
- 5 new unit tests in `ValueConverterTest`:
  - `includesFieldNameAndFormatHintInErrorMessageForTemporalTypes` — verifies rich message for `LocalDate`, `LocalDateTime`, `OffsetDateTime`.
  - `includesFieldNameInEnumErrorMessage` — verifies field name and enum type appear in enum parse failure.
  - `fallsBackToGenericMessageWhenFieldNameIsNull` — verifies format hint still included even without a field name.
  - `allKnownTemporalTypesHaveFormatHints` — asserts all six `java.time` types are registered in `TYPE_FORMAT_HINTS`.

## [1.0.6] - 2026-03-11

### Added
- `@Tmf630Response` annotation for fully transparent TMF630 response handling.
  - When placed on a controller method (or class) returning `Page<T>`, the library automatically resolves the HTTP status (`200`, `206`, or `416`), adds `Content-Range` / `X-Total-Count` / `X-Result-Count` headers, serializes the page content as a JSON array, and applies `fields=` query parameter selection — all without any boilerplate code.
  - Works at method level or class level (applies to every handler method in the controller).
  - Three usage layers: (1) fully transparent `@Tmf630Response` + `Page<T>` return, (2) manual `tmfPage()` + annotation for auto field selection, (3) fully manual with no annotation.
  - Optional `depth` attribute (`@Tmf630Response(depth = N)`) overrides the global `default-depth` for a specific endpoint. `depth=1` (the default) maps only the scalar sub-fields of any explicitly-named complex field, preventing lazy-load cascades into deeper associations; `depth=0` passes the raw object to Jackson (all getters called); `depth=2` expands one additional level. Explicit dot-paths always resolve regardless of depth. Resolution order: method-level `depth` → class-level `depth` → `opentmf.tmf630.field-selection.default-depth`.
- `Tmf630ResponseBodyAdvice` — a `ResponseBodyAdvice` that powers the `@Tmf630Response` annotation. Auto-configured via Spring Boot; non-Boot users can register it as a bean.
- `Tmf630Util.tmfPage(Page<T>, String fields)` — convenience overload that combines TMF630 page response construction with field selection in a single call.
- New configuration namespace `opentmf.tmf630.field-selection`:
  - `enabled` (default: `true`) — enables/disables the `@Tmf630Response` advice.
  - `default-depth` (default: `1`) — controls how deep nested objects are auto-expanded during field selection. Defaults to `1` so that when a client sends `fields=address`, the library maps only the scalar properties of the named field into an explicit sub-map; Jackson never receives the raw POJO and therefore never triggers lazy-load cascades into deeper associations (e.g. a `@OneToMany states` on `Address`).
- Java record support in `FieldSelectionUtil`.
  - Records are detected via `clazz.isRecord()` and their components discovered through `RecordComponent` API.
  - Both property discovery and value reading bypass `Introspector` for records, since Java 17's `Introspector` does not reliably recognize record accessor methods (`name()` vs `getName()`).
  - Flat records, nested records, record-inside-bean, and bean-inside-record combinations are all supported.
- New public overloads for depth-aware field selection with explicit field lists:
  - `fieldsToMap(Object obj, String fields, int depth)`
  - `fieldsToMapList(List<?> objects, String fields, int depth)`
  - The `depth` parameter controls how deep complex fields are auto-expanded when selected by name (e.g., `fields=child` with `depth=2` expands one nested level into child's complex sub-properties). Explicit dot-paths (e.g., `child.address.city`) always resolve regardless of depth.

### Changed
- **Breaking**: `FieldSelectionUtil` default depth changed from `1` to `0`. Overloads without an explicit `depth` parameter (`fieldsToMap(obj)`, `fieldsToMapList(list)`, `fieldsToMap(obj, fields)`, `fieldsToMapList(list, fields)`) now emit scalar properties only; complex sub-objects are not auto-expanded. Use the `depth` overloads (e.g., `fieldsToMap(obj, 1)`) to restore previous behavior.
- `Tmf630ResponseBodyAdvice` / `@Tmf630Response` default depth changed from `0` to `1`. Scalar sub-fields of any explicitly-named complex field are now included automatically; deeper associations (e.g. `@OneToMany`) remain excluded, preventing JPA lazy-load cascades. Use `@Tmf630Response(depth = 0)` or set `opentmf.tmf630.field-selection.default-depth=0` to opt out.
- `ErrorMessage` converted from a mutable POJO (with setters) to a Java record. JSON serialization is identical; constructor replaces setters.
- `Tmf630PagingSettings` converted from a manual immutable class to a Java record for consistency with `Tmf630FilterSettings`.
- `Tmf630Util.applyRangeHeaders` parameter `returned` widened from `int` to `long` for consistency with `total` and `offset`.
- `OffsetLimitPageRequest` now implements `equals`, `hashCode`, and `toString`.

### Fixed
- `FieldSelectionUtil`: broad field selector overwritten by narrow dot-path.
  - When both `child` and `child.name` appeared in `fields`, the dot-path recursion overwrote the broader auto-expansion. Changed `if` to `else if` in `parseFieldsRecursive` so the two branches are mutually exclusive.
- `FieldSelectionUtil`: `ClassCastException` with wildcard or bounded generic types.
  - `getType` now safely unwraps `WildcardType` (returns upper bound), `TypeVariable` (returns bound), and nested `ParameterizedType` (returns raw type) instead of performing an unchecked cast.
- `FieldSelectionUtil`: `java.sql.Timestamp`, `java.sql.Date`, and `java.sql.Time` treated as scalar values.
  - Added `java.sql` to the excluded-packages set so these types are no longer expanded into their bean properties (e.g., `nanos`).
- `FieldSelectionUtil`: `parseFields` is now depth-aware, delegating to `resolveProperties` for auto-expansion of matched complex fields instead of a hardcoded scalar-only loop.

### Docs
- New README section: **"Avoiding JPA lazy-load cascades — recommended patterns"**, placed directly after the `depth` semantics explanation.
  - **Pattern A (strongly recommended):** use a DTO/record as the repository return type. Because the DTO carries no JPA associations, serialization is always safe with or without `fields=`. Includes a complete code example (record DTO + `@Query` repository + `@Tmf630Response` controller).
  - **Pattern B:** restrict `fields=` to scalar field names; the library's `depth=1` default ensures the raw entity POJO is never handed to Jackson, so lazy association getters are never called.
  - **Pattern C:** when a nested association is genuinely needed, use `@EntityGraph` or `JOIN FETCH` to load it eagerly in a single query, then let `depth=1` prevent cascading into deeper levels.
  - Patterns-to-avoid table: OSIV, `@Transactional` on controller, and `depth=0` without `fields=`.
  - Recommendation callout: set `spring.jpa.open-in-view=false` for new projects so lazy-load problems surface as hard errors at development time rather than silent N+1 queries in production.
- Clarified `depth` semantics: `depth=0` passes the raw POJO to Jackson (all getters called, including lazy associations); `depth=1` maps only scalar sub-fields into an explicit `Map`, preventing any getter call on the named complex object.
- Clarified that `depth` is only consulted when a `fields=` query parameter is present; without `fields=`, raw entity objects are returned to Jackson unconditionally regardless of the `depth` setting.

### Tests
- Add 21 unit tests for `Tmf630ResponseBodyAdvice`: Page→200/206/416 handling, field selection on Page/List/single-object, null body, empty page/list, ResponseEntity-wrapped Page (skips status override), class-level annotation detection, default constructor, depth resolution (method-level, class-level, method-overrides-class, zero depth, global fallback), and depth-aware field selection.
- Add 14 integration tests for `@Tmf630Response`: fully transparent Page, partial content, 416, field selection, class-level annotation, empty page, manual `tmfPage()` + annotation, non-annotated endpoint isolation, method-level depth (depth=1 excludes second-level complex fields, depth=2 includes them), class-level depth inheritance, and method depth overriding class depth.
- Add 2 tests for `OffsetLimitPageRequest` equals/hashCode/toString.
- Add 3 tests for `Tmf630PagingSettings` record: accessors, defensive copy, equals/hashCode.
- Add 2 tests for `Tmf630Util.tmfPage(Page, String fields)` overload.
- Add tests for `Tmf630FieldSelectionProperties` defaults and setters.
- Add 6 tests for record field selection: flat record, explicit field selection, nested records with depth, record-inside-bean, bean-inside-record, and list of records.
- Add 6 tests for depth-aware field selection with explicit fields: depth 1/2/3, list mapping, explicit dot-path unaffected by depth, and backward compatibility with existing overload.
- Add regression tests for the three `FieldSelectionUtil` bug fixes: broad-vs-narrow selector, wildcard/TypeVariable/nested-ParameterizedType generics, and `java.sql.Timestamp` as scalar.

## [1.0.5] - 2026-03-03

### Fixed
- Add `offset`, `limit`, and `fields` to the reserved parameter set in `Tmf630PredicateArgumentResolver`.
  - Previously only `page`, `size`, and `sort` were reserved, causing TMF630 paging and field-selection parameters to be misinterpreted as attribute filter fields.
  - With `onUnknownField=REJECT` (default), requests combining attribute filtering with `offset`/`limit` would fail with `400 Bad Request`.

### Documentation
- Add "Reserved parameter names" section to the README explaining which query parameter names are skipped by attribute filtering, and how to filter by entity fields that share a reserved name using explicit operator suffixes (e.g., `offset.eq=5`).

### Tests
- Add unit test verifying `offset`, `limit`, `fields`, and `sort` are ignored by the predicate resolver.
- Add controller-level integration test combining attribute filtering with `offset`, `limit`, `fields`, and `sort` to prevent regression.

## [1.0.4] - 2026-03-03

### Added
- Enum-aware value conversion with automatic factory method discovery.
  - Before falling back to `Enum.valueOf`, the converter scans for `public static` methods that accept a single `String` and return the enum type.
  - Multiple factory methods are tried in order; exceptions are silently ignored.
  - Factory methods are discovered once per enum type and cached.

### Changed
- Bump Spring Boot BOM from `3.5.10` to `3.5.11`.
- Bump Maven Surefire and Failsafe plugins from `3.5.4` to `3.5.5`.

### Documentation
- Add "Prerequisites for attribute filtering" section covering required peer dependencies (QueryDSL JPA/MongoDB bindings, `querydsl-apt`, Spring Data starters) and what the toolkit provides transitively.
- Add "Combining predicates with path variables" section with a controller example for sub-resource endpoints (`GET /master/{id}/children`).
- Add "Enum field resolution" section explaining the factory method discovery chain with plain, case-insensitive, and multi-factory examples.

### Tests
- Add unit tests for enum conversion: plain enum, single factory, null-returning factory, multiple factories, and full-chain failure.

## [1.0.3] - 2026-02-17

### Fixed
- Parse signed TMF sort values consistently for both `Pageable` and `Sort` arguments.
- Handle plus-prefixed ascending sort when `+` is URL-decoded as whitespace (for example `sort=+transformationId` -> `sort= transformationId`).
- Prevent Spring Data property lookup errors for signed/whitespace sort tokens (for example `-createdOn` and ` transformationId` being treated as raw property names).
- Restore QueryDSL-generated Mongo test Q-types (for example `QMongoSearchEntity`) to prevent integration-test context startup failures.

### Tests
- Add unit test coverage for `TmfSortHandlerMethodArgumentResolver`.
- Add resolver test coverage for sort-only pageable requests (without `offset`/`limit`).
- Add parser test coverage for whitespace/plus sort normalization.
- Add controller-level auto-configuration integration tests for signed sort requests without TMF paging parameters.
- Add test-compile QueryDSL annotation processing path to keep generated test Q-classes stable.


## [1.0.2] - 2026-02-13
- Improve TMF630 filtering defaults, backend-aware nested-path handling, and docs.
  - add implicit-eq fallback for dotted attribute keys with unknown suffixes when implicit eq is enabled
  - fix deep nested keys (for example `a.b.c=...`) to parse as field-path `eq` instead of unknown-operator errors
  - split nested-path configuration into backend-specific settings:
    - `opentmf.tmf630.attribute-filtering.allow-nested-paths-jpa`
    - `opentmf.tmf630.attribute-filtering.allow-nested-paths-docdb`
  - resolve nested-path behavior per root type in runtime settings (`@Entity` -> JPA setting, `@Document` -> docdb setting)
  - propagate backend-aware nested-path resolution through attribute filtering and JsonPath filter translation
  - update JsonPath predicate builder internals to use resolved nested-path policy consistently, including array-correlation flow
  - change default allowlist mode from `DENY_ALL` to `ALLOW_ALL` for out-of-the-box filtering usability
  - remove deprecated legacy nested-path property bridge (`allowNestedPaths`) from autoconfigure properties
  - update and extend tests across core and autoconfigure modules for:
    - new parser fallback behavior
    - backend-specific nested-path settings
    - removed deprecated property bridge
    - Mongo integration test context stability
  - refactor Mongo IT to use an inline test controller in the test app for reliable context loading under verify/failsafe
  - refresh README configuration documentation with:
    - default behavior scenario
    - minimal override YAML scenario
    - full non-default YAML scenario
    - backend-specific nested-path guidance (JPA vs docdb)
    - explicit safer production recommendation (`DENY_ALL` + allowlisted fields per entity)

## [1.0.1] - 2026-02-11

### Added
- `filter=` JsonPath support (restricted subset) merged into the same predicate flow.
- Request-level merge override between attribute filters and `filter=` via `filter.combineWithAttributes=AND|OR`.
- Mongo-oriented array-correlation support in `filter=` with strict same-element behavior (`$elemMatch` translation).
- Dedicated integration profiles for SQL database validation using Testcontainers (PostgreSQL, MariaDB, Microsoft SQL Server, Oracle XE, IBM DB2).

### Documentation
- Expanded root README with end-to-end usage, operator reference, backend support scope, and tested database matrix.
- Added explicit Mongo and JPA `filter=` support boundaries and `400` error conditions.

## [1.0.0] - 2026-02-10
- Initial release.

