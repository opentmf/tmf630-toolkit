# tmf630-toolkit

> **This is a server-side library.** It runs inside your Spring Boot backend, translates
> incoming HTTP query parameters into database predicates, and provides helper annotations
> and utilities to serve TMF-630 compliant responses (paging headers, range status codes,
> field selection). It is not a client SDK and has no relationship to any client-side
> filtering or JavaScript runtime.

`tmf630-toolkit` is the adaptation of TMF-630 REST API Design Guidelines for Spring Web MVC.

When a Spring Boot–based microservice references this library, it automatically gains
TMF630-style paging/sorting and advanced filtering capabilities through configuration —
no custom query parsing code required. Using the library from other Spring-based projects
is also possible but requires explicit bean wiring.

Clients can request *"only records 51–100"*, *"sort by surname descending"*, or *"find
people born after 1990 whose surname starts with D"* using standard query parameters. In
addition to the query parameters, clients can send a JSONPath expression in the optional
`filter=` parameter to express grouped conditions (parentheses, `&&`/`||`, comparison
operators) in a single expression. When the backend is a document database (MongoDB), the
filter grammar also allows array correlation via `$elemMatch`.

Release notes and version history are in [`CHANGELOG.md`](./CHANGELOG.md). A section-by-
section TMF-630 v4.x compliance summary is in
[TMF-630 compliance summary](#tmf-630-compliance-summary) below.

## Backend modes supported

The toolkit's TMF-630 query contract runs on top of five distinct persistence modes.
**Modes 1, 2, and 4 are direct implementations of the TMF-630 spec.** Modes 3 and 5
add a **master-detail split** on top of modes 2 and 4 respectively — a toolkit-specific
extension for parents with large child collections (canonical
`ProductOrder.productOrderItem`, 500+ items per parent in production). The split is
opaque to the TMF-630 URL contract: clients see the same request/response shape as
they would against a non-split backend.

1. **JPA** — any Hibernate-compatible dialect. TMF-630 filter/sort/paging/fields against
   a relational-mapped `@Entity` via QueryDSL. See
   [handbook section 6](#6-controller-usage--three-levels).
2. **Mongo** — MongoDB 4.0+. Same TMF-630 shape against a `@Document`-mapped domain.
   See [handbook section 6](#6-controller-usage--three-levels) plus
   [section 12](#12-correlated-sort-mongodb) for correlated sort.
3. **Mongo with master-detail split** *(toolkit extension)* — as (2), but a large child
   collection lives in a companion Mongo collection with `parentId` back-reference and
   `itemOrder` index. Server-side merge on read (capped at
   `maxInlineItems`), atomic multi-collection writes. See
   [handbook section 14](#14-master-detail-split--mongo).
4. **PostgreSQL with JSONB columns as a document DB** — Postgres tables where a
   `payload jsonb` column holds the full domain. Same TMF-630 query contract via native
   Postgres SQL/JSON path (`payload @? jsonpath`, `jsonb_path_query`) — no ORM object
   graph, no lazy-load surface. See [handbook section 13](#13-postgresql-with-jsonb-as-a-document-db).
5. **PostgreSQL with JSONB columns as a document DB and master-detail split**
   *(toolkit extension)* — as (4), but the child collection lives in a companion table
   with `parent_id` FK, composite PK `(parent_id, item_id)`, and per-parent
   `item_order` index. Server-side merge on read, transactional multi-table writes.
   See [handbook section 15](#15-master-detail-split--postgresql-jsonb).

## Capability matrix by backend

All spec references below are to the seven-part **TMF-630 REST API Design Guidelines**:
Part 1 at **v4.0.2**, Parts 2–7 at **v4.0.0** (the current TM Forum public release set; version numbers taken from each PDF's own metadata, not its filename).
The "TMF-630 artefact" column names the exact document and, where the source doc
numbers its subsections, the section number; Part 6 doesn't number its subsections in
its TOC, so those rows name the subsection heading verbatim.

Legend: `✓ Yes` (full support; may have documented prerequisites) • `~ Partial` (see linked note) • `↗ via …` (delivered by a sibling library) • `— N/A` (feature doesn't apply architecturally to this backend) • `⊘ Won't do` (deliberate non-implementation on design grounds) • `✗ No` (real gap; not implemented).
Rows 1–12 describe direct TMF-630 features; rows 13–15 are toolkit-specific
extensions; rows 16–17 cover TMF-630 Part 4 §2.

| # | TMF-630 artefact — description | JPA | Mongo | PostgreSQL JSONB |
|---|---|---|---|---|
| 1 | **Part 1 v4.0.2 §4.3** — `fields=` partial representation | ✓ Yes | ✓ Yes | ✓ Yes |
| 2 | **Part 1 v4.0.2 §4.4** — attribute filtering (26 operators) | ✓ Yes | ✓ Yes | ✓ Yes |
| 3 | **Part 1 v4.0.2 §4.5** — pagination (`offset`/`limit`, `X-Total-Count`, `206`) | ✓ Yes | ✓ Yes | ✓ Yes |
| 4 | **Part 1 v4.0.2 §4.5** — `Link` header pagination navigation | ✓ Yes | ✓ Yes | ✓ Yes |
| 5 | **Part 1 v4.0.2 §4.7** — sorting (`+`/`-` direction, multi-field, dotted) | ✓ Yes | ✓ Yes | ✓ Yes |
| 6 | **Part 6 v4.0.0 "Collection filtering using JSONPath"** — basic `filter=` grammar (`==`, `!=`, `>`, `>=`, `<`, `<=`, `&&`, `\|\|`, `!`) | ✓ Yes | ✓ Yes | ✓ Yes |
| 7 | **Part 6 v4.0.0 "Collection filtering using JSONPath"** — array correlation `arr[?(@.x==...)]` | ✓ Yes — requires the collection to be a JOIN-mapped `@OneToMany`/`@ManyToMany`/`@ElementCollection` ([note](#jpa-filter-support-scope)) | ✓ Yes (`$elemMatch`) | ✓ Yes (native SQL/JSON path) |
| 8 | **Part 6 v4.0.0 "JSON Path"** — positional index `[N]` in `filter=` | ✓ Yes (single-hop) — requires `@OrderColumn` on the target collection so element position is defined | ✓ Yes | ✓ Yes |
| 9 | **Part 6 v4.0.0 "JSON Path"** — `length() == N` on `filter=` | ✓ Yes | ✓ Yes | ✓ Yes |
| 10 | **Part 6 v4.0.0 "Partial resource representation using JSONPath"** — `fields=` with JSONPath predicates / bracket-list forms (`fields=note[?(@.author=='X')]`, `fields=['id','href',...]`) | ⊘ Won't do — the spec asks for **envelope-preserving prune-in-place** (return the parent with its arrays trimmed by predicate). Our separation of row selection (`filter=`) and column selection (`fields=`) can't express that, and merging them into `fields=` overlaps `filter=` with no defined precedence. Client-side workarounds (`JsonPath.read`, `opentmf-api-clients`' client-side filter) don't close it either — both **extract** matching sub-elements and lose the parent envelope. For large embedded arrays, master-detail split ([rows 13–15](#capability-matrix-by-backend)) is the architectural answer; anything smaller is best solved with a purpose-built endpoint. | ⊘ same | ⊘ same |
| 11 | **Part 6 v4.0.0 "Sorting selector"** — correlated `sort=arr[key=X].value` | ~ Partial — multi-hop chains + `min()`/`max()` + direction-aware implicit reducer; positional `[N]` / coercions / full JsonPath still rejected ([note](#12-correlated-sort-mongodb)) | ✓ Yes ([aggregation module](#spring-boot--mongodb-backed-services-adding-correlated-sort)) | ✓ Yes (native SQL/JSON path) |
| 12 | **Part 1 v4.0.2 §3.3 + §3.4** — status codes + uniform error body | ✓ Yes | ✓ Yes | ✓ Yes |
| 13 | *Toolkit extension* — `@Tmf630*SplitCollection` master-detail split | — N/A — JPA's normalized schema already stores parent and children in separate tables; nothing to split | ✓ Yes ([section 14](#14-master-detail-split--mongo)) | ✓ Yes ([section 15](#15-master-detail-split--postgresql-jsonb)) |
| 14 | *Toolkit extension* — split-collection sub-endpoint controller | — N/A — same | ✓ Yes | ✓ Yes |
| 15 | *Toolkit extension* — top-level `filter=` OR across parent + split | — N/A — same | ✓ Yes (`$unionWith`) | ✓ Yes (SQL `OR`) |
| 16 | **Part 4 v4.0.0 §2.5** — versioned resource path form `/{id}:(version=X)` + latest-version resolver | ✓ Yes | ✓ Yes | ✓ Yes |
| 17 | **Part 4 v4.0.0 §2.6** — RBAC (role-based access control on versioned resources) | ↗ via [`opentmf/openid-rbac-security`](https://github.com/opentmf/openid-rbac-security) — sibling library from the same opentmf project family | ↗ same | ↗ same |

Rows 13–15 (split-and-merge) are toolkit-specific extensions not covered by TMF-630 today.
The URL contract exposed to clients stays TMF-630 conformant — the extension is entirely
server-side.

## Table of contents

- [Backend modes supported](#backend-modes-supported)
- [Capability matrix by backend](#capability-matrix-by-backend)
- [What you get](#what-you-get)
- [Requirements](#requirements)
- [Prerequisites for attribute filtering](#prerequisites-for-attribute-filtering)
- [Dependency management](#dependency-management)
- [Developer handbook](#developer-handbook)
  - [1) Example domain and sample data](#1-example-domain-and-sample-data)
  - [2) Full QueryDSL operator reference](#2-full-querydsl-operator-reference)
  - [3) `filter=` JSONPath grammar](#3-filter-jsonpath-grammar)
  - [4) Paging, sorting, and response headers](#4-paging-sorting-and-response-headers)
  - [5) Field selection with `@Tmf630Response`](#5-field-selection-with-tmf630response)
  - [6) Controller usage — three levels](#6-controller-usage--three-levels)
  - [7) Combining predicates with path variables](#7-combining-predicates-with-path-variables)
  - [8) Value types — dates, datetimes, enums](#8-value-types--dates-datetimes-enums)
  - [9) Error response shapes](#9-error-response-shapes)
  - [10) Avoiding JPA lazy-load cascades](#10-avoiding-jpa-lazy-load-cascades)
  - [11) Full combined scenario](#11-full-combined-scenario)
  - [12) Correlated sort (MongoDB)](#12-correlated-sort-mongodb)
  - [13) PostgreSQL with JSONB as a document DB](#13-postgresql-with-jsonb-as-a-document-db)
  - [14) Master-detail split — Mongo](#14-master-detail-split--mongo)
  - [15) Master-detail split — PostgreSQL JSONB](#15-master-detail-split--postgresql-jsonb)
  - [16) Entity versioning (TMF-630 Part 4 §2)](#16-entity-versioning-tmf-630-part-4-2)
  - [17) Undeclared query parameters (3.5.0)](#17-undeclared-query-parameters-350)
  - [18) Meters for the queries behind a list (3.7.0)](#18-meters-for-the-queries-behind-a-list-370)
- [Reference](#reference)
  - [Module layout](#module-layout)
  - [Configuration prefixes](#configuration-prefixes)
  - [Configuration scenarios](#configuration-scenarios)
  - [Backend-specific nested-path guidance (JPA vs Mongo)](#backend-specific-nested-path-guidance-jpa-vs-mongo)
  - [`filter=` JSONPath syntax (Jayway 3.x)](#filter-jsonpath-syntax-jayway-3x)
  - [Mongo `filter=` support scope](#mongo-filter-support-scope)
  - [JPA `filter=` support scope](#jpa-filter-support-scope)
  - [When `filter=` returns 400](#when-filter-returns-400)
  - [When sort / paging / fields parameters return 400](#when-sort--paging--fields-parameters-return-400)
  - [Spring Data Mongo entity-mapping gotchas](#spring-data-mongo-entity-mapping-gotchas)
  - [TMF-630 compliance summary](#tmf-630-compliance-summary)
- [POC databases used](#poc-databases-used)
- [Build](#build)
- [License](#license)

## What you get

- TMF-630 attribute filtering — 26 operators mapped to QueryDSL `Predicate` (see
  [operator reference](#2-full-querydsl-operator-reference)).
- TMF-630 JSONPath `filter=` support merged into the same QueryDSL pipeline. On MongoDB,
  strict same-element array correlation via `$elemMatch`. Positional index `[N]` and
  `length() == N` on collections since 2.1.5.
- TMF-630 paging (`offset` / `limit`) and sorting (`sort=` with `+`/`-` direction, comma-
  separated multi-field, dotted nested paths).
- TMF-630 response envelope — `Content-Range`, `X-Total-Count`, `X-Result-Count`,
  `Link` (2.1.5), and `200` / `206` / `416` status differentiation.
- TMF-630 `fields=` partial representation via `@Tmf630Response`. `fields=none` returns
  only `id` / `href`; identity fields are always present.
- Uniform TMF-630 error body (`code`, `status`, `reason`, `message`, plus optional
  `referenceError`, `@type`, `@schemaLocation`) across `filter=` / `sort=` / paging /
  range errors.
- Correlated sort (MongoDB) — JSONPath (`$.arr[?(@.name=='k')].value`) and simple-rich
  (`arr[name=k].value`) grammars, both compiled to a single `Aggregation` pipeline. Ships
  in the optional `tmf630-toolkit-mongo-aggregation` module.
- Correlated sort (JPA, since 3.0.0) — rich `sort=field[key=value].leaf` against a
  JOIN-mapped `@OneToMany`/`@ManyToMany`/`@ElementCollection`, including multi-hop
  chains (`a[k=v].b[k=v].leaf`), explicit `min()`/`max()` aggregators, and a
  direction-aware implicit reducer (matches Mongo's `$min`/`$max`). Ships in the optional
  `tmf630-toolkit-jpa-correlated-sort` module.
- **PostgreSQL-with-JSONB backend (3.0.0)** — full TMF-630 query contract against a
  Postgres `payload jsonb` column via native SQL/JSON path. Ships in the optional
  `tmf630-toolkit-jsonb` module. See [handbook §13](#13-postgresql-with-jsonb-as-a-document-db).
- **Master-detail split (3.0.0)** — annotation-driven "parent doc + large child
  collection stored in a companion table/collection" pattern with server-side merge on
  read and atomic multi-store writes. Available for MongoDB via
  `tmf630-toolkit-mongo-split-collection` ([handbook §14](#14-master-detail-split--mongo))
  and for PostgreSQL JSONB via `tmf630-toolkit-jsonb`
  ([handbook §15](#15-master-detail-split--postgresql-jsonb)). Includes split-aware `filter=`
  routing across three Mongo pipeline shapes (parent-first `$lookup`, item-first
  `$group+$lookup`, `$unionWith` for OR).
- **Undeclared query-parameter guard (3.5.0)** — opt-in `IGNORE`/`WARN`/`REJECT` for
  query parameters a hand-written read does not declare, derived from the handler
  signature, plus a handler ↔ OAS parity helper for contract tests. See
  [handbook §17](#17-undeclared-query-parameters-350).
- **Meters for the queries behind a list (3.7.0)** — with a Micrometer `MeterRegistry`, a
  timer for the total-count query of the lists the toolkit runs itself, and a counter of
  JSONB lists sorted on a path no declared column serves. See
  [handbook §18](#18-meters-for-the-queries-behind-a-list-370).
- Works in both Spring Boot and plain Spring projects.

## Requirements

| Requirement    | Version                                     | Enforced by                                     |
| -------------- | ------------------------------------------- | ----------------------------------------------- |
| Java           | 17 (exact major; no 18+)                    | `maven-enforcer-plugin` — `[17,18)`             |
| Maven          | 3.9.x                                       | `maven-enforcer-plugin` — `[3.9,3.10)`          |
| Spring Boot    | 4.1.x and 4.2.x (BOM-aligned)               | Parent `pom.xml` `spring-boot.version=4.2.0`    |
| Java persistence backend | JPA (any Hibernate-compatible dialect) **or** MongoDB 4.0+ | See [Prerequisites for attribute filtering](#prerequisites-for-attribute-filtering) |

Consuming applications don't inherit the enforcer constraints — only the toolkit's own
build is bounded to Java 17 and Maven 3.9.x. If you consume the released artifacts you
just need Spring Boot 4.1.x or 4.2.x on your classpath: the toolkit is built against 4.2.0,
and its whole test suite also passes against 4.1.2 (`-Dspring-boot.version=4.1.2`).

## Prerequisites for attribute filtering

The toolkit provides query-string-to-predicate translation but does **not** ship a
specific persistence backend. Your service must add the QueryDSL binding for the backend
it uses, plus a compile-time annotation processor to generate Q-classes from your entity
models.

### JPA backend

```xml
<!-- QueryDSL JPA binding (runtime) -->
<dependency>
  <groupId>com.querydsl</groupId>
  <artifactId>querydsl-jpa</artifactId>
  <classifier>jakarta</classifier>
</dependency>

<!-- Q-class generation (compile-time only) -->
<dependency>
  <groupId>com.querydsl</groupId>
  <artifactId>querydsl-apt</artifactId>
  <classifier>jakarta</classifier>
  <scope>provided</scope>
</dependency>
```

Your repository must extend `QuerydslPredicateExecutor`:

```java
public interface PersonRepository
    extends JpaRepository<Person, Long>, QuerydslPredicateExecutor<Person> {}
```

### MongoDB backend

```xml
<!-- QueryDSL MongoDB binding (runtime) -->
<dependency>
  <groupId>com.querydsl</groupId>
  <artifactId>querydsl-mongodb</artifactId>
</dependency>

<!-- Q-class generation (compile-time only) -->
<dependency>
  <groupId>com.querydsl</groupId>
  <artifactId>querydsl-apt</artifactId>
  <classifier>jakarta</classifier>
  <scope>provided</scope>
</dependency>
```

Mongo entities must be annotated with `@QueryEntity` (from `com.querydsl.core.annotations`)
in addition to `@Document`:

```java
@QueryEntity
@Document("persons")
public class Person { ... }
```

Your repository must extend `QuerydslPredicateExecutor`:

```java
public interface PersonRepository
    extends MongoRepository<Person, String>, QuerydslPredicateExecutor<Person> {}
```

### Spring Data starter

Whichever backend you use, the corresponding Spring Data starter must be on the classpath:

- **JPA**: `spring-boot-starter-data-jpa`
- **MongoDB**: `spring-boot-starter-data-mongodb`

These are typically already present in your service. The toolkit does not pull them
transitively because it is backend-agnostic.

### What the toolkit provides transitively (no action needed)

- `querydsl-core` — the predicate API used internally
- `spring-data-commons` — shared Spring Data types (`Pageable`, `Page`, `Sort`,
  `QuerydslPredicateExecutor`)
- `json-path` — used for `filter=` JSONPath parsing

## Dependency management

### First: import opentmf dependency versions

This manages the versions of all opentmf libraries so they stay compatible:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.opentmf</groupId>
      <artifactId>opentmf-versions</artifactId>
      <version>RELEASE</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
```

### Then choose your dependencies

#### Spring Boot (recommended one-liner)

```xml
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-all</artifactId>
</dependency>
```

#### Spring Boot (pick only what you need)

```xml
<!-- Paging/sorting -->
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-paging-sorting-autoconfigure</artifactId>
</dependency>

<!-- QueryDSL filtering -->
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-attribute-filtering-autoconfigure</artifactId>
</dependency>
```

#### Spring Boot — MongoDB-backed services adding correlated sort

If your service is MongoDB-backed and you want to accept correlated sort terms (e.g. sort
by the value of an array element identified by a predicate), add the optional Mongo
aggregation module **in addition to** the autoconfigure modules above:

```xml
<!-- Optional: correlated-sort Aggregation executor for Mongo backends -->
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-mongo-aggregation</artifactId>
</dependency>
```

Adding this dependency:
- Pulls `spring-data-mongodb` and `querydsl-mongodb` (with the legacy `mongo-java-driver`
  excluded — Spring Boot 4's `mongodb-driver-core` is used).
- Auto-registers a `Tmf630MongoCorrelatedSortExecutor` bean when a `MongoTemplate` is on
  the classpath.
- Adds the `TmfRichPageable` controller parameter binding — the recommended
  two-parameter shape (see [section 12](#12-correlated-sort-mongodb)). `TmfSort` is also
  bound for the alternative three-parameter `(Predicate, TmfSort, Pageable)` shape.
  Both are wired by the rich resolvers in `paging-sorting-autoconfigure`, registered
  alongside the existing `Sort` and plain `Pageable` resolvers — plain-only controllers
  stay unchanged.

JPA-only and other non-Mongo services should **not** add this dependency. The base
toolkit's plain `Sort` resolver continues to 400 on correlated terms, which is the
correct behaviour for a JPA backend.

#### Spring Boot — JPA-backed services adding correlated sort (3.0.0)

JPA-backed services that need correlated sort against a JOIN-mapped
`@OneToMany` / `@ManyToMany` / `@ElementCollection` (canonically the TMF
characteristics pattern `characteristics[name=X].value`) add the optional
JPA aggregation module:

```xml
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-jpa-correlated-sort</artifactId>
</dependency>
```

Adding this dependency:
- Requires `spring-data-jpa` + `querydsl-jpa` (usually already present in
  a JPA service).
- Auto-registers a `Tmf630JpaCorrelatedSortExecutor` bean when an
  `EntityManager` bean is on the context.
- Scope in 3.0.0:
  - `sort=field[key=value].leaf` — single-hop rich sort.
  - `sort=a[k=v].b[k=v].leaf` — multi-hop chains, any depth (each hop must be
    a JOIN-mapped `@OneToMany`/`@ManyToMany`/`@ElementCollection`).
  - `sort=min(...)` / `sort=max(...)` — explicit aggregators; direction is
    orthogonal (`sort=-min(x)` = descending by per-parent min).
  - Direction-aware implicit reducer for multi-match children: ASC → MIN,
    DESC → MAX (matches Mongo executor).
  - `nulls-last` honored via `opentmf.tmf630.paging.nulls-last` across
    plain and rich terms.

  Still rejected with clear messages (JSONB backend takes over for these):
  full JsonPath sort grammar (`$.arr[?(...)].leaf`), positional `[N]`,
  wildcards `[*]`, and coercions `num()`/`str()`/`date()`.

### Plain Spring (manual wiring)

```xml
<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-paging-sorting-core</artifactId>
</dependency>

<dependency>
  <groupId>org.opentmf.query</groupId>
  <artifactId>tmf630-toolkit-attribute-filtering-core</artifactId>
</dependency>
```

Dependency versions are aligned via Spring Boot BOM `4.1.0`.

## Developer handbook

### 1) Example domain and sample data

Every handbook example below uses the same tiny domain:

- `id` (Long)
- `name` (String)
- `surname` (String)
- `birthdate` (LocalDate)
- `sex` (String, e.g. `female` / `male`)

Endpoint: `GET /api/persons`

| id  | name   | surname | birthdate  | sex    |
| --- | ------ | ------- | ---------- | ------ |
| 1   | Alice  | Doe     | 1992-05-10 | female |
| 2   | Bob    | Smith   | 1988-11-23 | male   |
| 3   | Carol  | Doe     | 2001-01-17 | female |
| 4   | David  | Brown   | 1995-09-02 | male   |
| 5   | Eva    | Stone   | 1998-04-05 | female |
| 6   | Fiona  | Blake   | 1994-12-21 | female |
| 7   | Grace  | Miller  | 2003-07-30 | female |
| 8   | Hannah | Wilson  | 1991-02-14 | female |
| 9   | Irene  | Moore   | 1985-10-01 | female |
| 10  | Julia  | Clark   | 1996-06-11 | female |

### 2) Full QueryDSL operator reference

**This section is the toolkit's API surface.** Every operator listed here is available
through the standard query-string form `?field.operator=value` — and, when
`implicit-eq-enabled=true` (the default), also through the bare form `?field=value`
(which is treated as `?field.eq=value`).

With `implicit-eq-csv-or=true` (the default), an implicit-eq value is a TMF-630 value
list: commas express OR. So `field=a,b` matches `a` OR `b`, exactly like
`field=a&field=b` or `field.in=a,b`. Use explicit `field.eq=a,b` (or the `\,` escape) to
match a literal value containing a comma; explicit single-value operators never split.

With `implicit-eq-semicolon-or=true` (the default), TMF-630 Part 1 §4.4 explicit `;`
ORing is also supported: `field=a;b` and the repeated-pair form `field=a;field=b` (the
redundant `field=` prefix inside the value is stripped). Semicolons compose with commas —
`field=a,b;c` matches `a` OR `b` OR `c`. Same escape hatches apply: explicit operators
never split, and `\;` embeds a literal semicolon. A `;`-segment prefixed with a
*different* key (`?a=x;b=y`) is kept as a literal element — cross-attribute `;` pairs
are out of scope. Servlet containers URL-decode `%3B` to `;` before the toolkit sees the
value, so an encoded semicolon is indistinguishable from a raw one; use `\;` (or an
explicit operator) to transmit a literal semicolon.

#### Operator table

| Operator suffix | Meaning                        | Example                                                                |
| --------------- | ------------------------------ | ---------------------------------------------------------------------- |
| `eq`            | equals                         | `name.eq=Alice`                                                        |
| `ne`            | not equals                     | `surname.ne=Smith`                                                     |
| `eqi`           | equals ignore case             | `name.eqi=alice`                                                       |
| `nei`           | not equals ignore case         | `surname.nei=smith`                                                    |
| `gt`            | greater than                   | `birthdate.gt=1990-01-01`                                              |
| `gte`           | greater than or equal          | `birthdate.gte=1990-01-01`                                             |
| `lt`            | less than                      | `birthdate.lt=2000-01-01`                                              |
| `lte`           | less than or equal             | `birthdate.lte=2000-01-01`                                             |
| `between`       | value range (2 values)         | `birthdate.between=1990-01-01&birthdate.between=1999-12-31`            |
| `in`            | in set (multi-value)           | `surname.in=Doe&surname.in=Brown` _or_ `surname.in=Doe,Brown`          |
| `nin`           | not in set (multi-value)       | `surname.nin=Smith&surname.nin=Jones` _or_ `surname.nin=Smith,Jones`   |
| `isnull`        | is null (no value)             | `name.isnull`                                                          |
| `isnotnull`     | is not null (no value)         | `surname.isnotnull`                                                    |
| `like`          | SQL LIKE (with `%`/`_`)        | `name.like=A%`                                                         |
| `likei`         | SQL LIKE ignore case           | `name.likei=a%`                                                        |
| `contains`      | substring match                | `surname.contains=ow`                                                  |
| `containsi`     | substring match ignore case    | `surname.containsi=OW`                                                 |
| `startswith`    | starts with                    | `name.startswith=Da`                                                   |
| `startswithi`   | starts with ignore case        | `name.startswithi=da`                                                  |
| `endswith`      | ends with                      | `surname.endswith=oe`                                                  |
| `endswithi`     | ends with ignore case          | `surname.endswithi=OE`                                                 |
| `regex`         | regular expression match       | `name.regex=^A.*`                                                      |
| `regexi`        | regex match ignore case        | `name.regexi=^a.*`                                                     |

**26 operators total**, when the case-insensitive variants and multi-value operators are
counted separately.

`contains`, `startswith`, `endswith` and their `i` forms match their value literally on every
backend: `surname.contains=50%` finds "50% off", not "500 off", and a `_` or a backslash in the
value is a plain character. `like` and `likei` take a pattern, in which `%` and `_` are wildcards.

#### What `ne`, `nin` and `!=` mean on each backend

The negative operators (`ne`, `nei`, `nin`, and `!=` in `filter=`) do not mean the same thing on
every backend when the value is missing or null, or when the path crosses an array:
- Mongo reads "not equal" as "every row `eq` would not return";
- SQL (JPA, and the JSONB URL operators) reads it as "a value is present and differs".

Each backend keeps its released meaning. This is decided, not left open (ledger #4247): there is
no unification and no setting. A row without the field is matched on Mongo and not on JSONB or
JPA. Through a list, Mongo answers "no element equals" and the other two "some element differs".

| Request | Mongo | JPA | JSONB |
| --- | --- | --- | --- |
| `t.ne=v` (or `t.nin=v`), `t` missing or null | matches | no match (SQL `NULL <> 'v'` is unknown) | no match |
| `filter=$[?(@.t != 'v')]`, `t` missing | matches | no match | no match |
| `filter=$[?(@.t != 'v')]`, `t` a JSON null | matches | no match (a column has no "present but null") | matches |
| `items.b.ne=x`, through an array | no element's `b` equals `x` (also an empty array, and a row without the array) | not supported: Hibernate refuses a URL path through a `@OneToMany` (HTTP 500); use `filter=` | some element's `b` is a value other than `x` |
| `filter=$[?(@.items[?(@.b != 'x')])]` | some element whose `b` is not `x`, missing or null | some element whose `b` is a value other than `x` | some element whose `b` is not `x`, or is a JSON null |

A scalar or an object stored where a `List` field is declared: on Mongo it matches as one element
(`?tags=alpha` finds a stored `"alpha"` as well as `["alpha","bravo"]`), as Mongo's query language
does; on JSONB it holds no element and matches nothing; a JPA collection cannot hold it. Measured by
the compatibility report (Mongo 8.0.5, PostgreSQL 18.1). Mongo answered the same in 3.5.2; JSONB
then compared the field's text, so it found the scalar and missed the list (fixed in 3.6.0).

#### What an ordering operator means on an enum field

`gt`, `gte`, `lt`, `lte` and `between` on an enum field compare the **stored value as text**,
never the declaration order of the constants. The URL value is read as the constant first (by its
name or, since 3.6.0, by its wire value), then written as that backend stores it. Measured by the
compatibility report, with `enum Color { RED, GREEN }` and
`enum Stage { IN_PROGRESS("inProgress"), DONE("done") }` (`@JsonValue` on the wire value):

| Backend | What is compared | `?color.gt=GREEN` | `?stage.gt=done` (or `=DONE`) |
| --- | --- | --- | --- |
| JSONB | the payload's text (the name of a plain enum, the wire value of a `@JsonValue` one) with the constant's stored text, in the database's collation | finds `RED` | finds `"inProgress"`; `?stage.lt=done` finds a stored `"IN_PROGRESS"` and a number `7`, by their text, in the report database's order |
| Mongo | the stored string with the constant's **name**, which Spring Data writes for an enum, in binary order | finds `RED` | compares with `"DONE"`: finds `"IN_PROGRESS"` (and any stored `"inProgress"` or `"done"`) |
| JPA, `@Enumerated(EnumType.STRING)` | the column's name, in the database's collation | finds `RED` | finds `IN_PROGRESS` |
| JPA, `@Enumerated(EnumType.ORDINAL)` (JPA's default) | the column holds the ordinal | not covered by the report | not covered by the report |

So an ordering on an enum whose names and wire values sort differently answers differently per
backend: compare by an explicit field, or avoid ordering an enum, where the order matters.

#### URL-encoded operator literal forms (TMF-630 Part 1 §4.4)

Per TMF-630 Part 1 §4.4, the operator can also be embedded in the parameter *name*
(URL-encoded) rather than the suffix. Both forms map onto the same operators:

| Encoded          | Decoded name          | Equivalent suffix form                                    |
| ---------------- | --------------------- | --------------------------------------------------------- |
| `%3E` / `%3E%3D` | `field>v` / `field>=v` | `field.gt=v` / `field.gte=v`                              |
| `%3C` / `%3C%3D` | `field<v` / `field<=v` | `field.lt=v` / `field.lte=v`                              |
| `%3D%3D`         | `field==v`             | `field.eq=v` (explicit — never value-list split)          |
| `%3D~`           | `field=~pattern`       | `field.regex=pattern`                                     |

The spec's ORING example `?dateTime%3C2013-04-20;dateTime%3C2017-04-20` (one decoded name
carrying two expressions) folds the same way as repeated parameters.

#### Notes

- `regex` / `regexi` require `opentmf.tmf630.attribute-filtering.regex.enabled=true`
  (default `false`). Max pattern length is bounded by
  `opentmf.tmf630.attribute-filtering.regex.max-length` (default `256`). **On JSONB the cap is
  an opt-in**, `opentmf.tmf630.jsonb.apply-regex-max-length=true` (since 3.6.0; before, JSONB
  never applied it, and the default keeps that). A service that accepts regex from its callers
  should turn it on: the pattern runs on the database.
- **JPA roots render the LIKE-expressible subset (3.4.0).** On an `@Entity` root the
  toolkit translates the pattern to an escaped SQL `LIKE` itself: literal characters
  (a typed `%` or `_` matches itself), `\`-escaped metacharacters, `.` (any one
  character), `.*` / `.*?` (any sequence), a leading `^` and a trailing `$` as anchors,
  and `regexi` / the `i` flag as `lower(column) LIKE lower(pattern)`. An unanchored side
  is padded, so `name.regex=p` is *contains* `p`, `name.regex=^p` is *starts with*, and
  `name.regex=^p$` is *equals* — the same rows Mongo and JSONB return for the same
  URL. Anything the subset cannot express (`+`, `?` outside `.*?`, `[...]`, `(...)`,
  `{n}`, `|`, `\d` and friends, `^`/`$` away from the ends) is a `400` whose message
  names the subset. For full regex on Postgres use the JSONB backend (native `~` /
  `~*`), or MongoDB. The pre-3.4.0 opt-in
  `opentmf.tmf630.attribute-filtering.regex.allow-jpa-like-semantics` is inert and
  deprecated for removal.
- `between`, `in`, `nin` are multi-value operators. Values can be provided either as
  repeated query parameters (`?key.in=A&key.in=B`) or as a single comma-separated list
  (`?key.in=A,B`). A literal comma inside a value can be escaped with `\,`. The two
  forms can be mixed in one request.
- Unknown fields/operators are validated by `on-unknown-field` and
  `on-unknown-operator` (both default `REJECT`).
- JSONPath `filter=` uses a separate policy `on-unknown-json-path-field` (default
  `IGNORE`). **Under `IGNORE` the Mongo and JPA terminals drop the comparison on an unknown
  field**, so the request answers as if that part of the filter were not there: a mistyped field
  in `filter=$[?(@.stauts == 'NEW')]` returns every row. Set `REJECT` to answer such a request
  with a 400 instead. The JSONB terminal never drops it: an unknown field matches nothing, under
  either setting.

#### Null-check widening (`MISSING_ONLY` vs `NULLISH`)

TMF-630 defines no null-test operator; Part 6's `[?(!@.field)]` glosses as *"items that
do not have the property"*. The toolkit's default (`isnull-semantics: MISSING_ONLY`)
mirrors that: `?attr.isnull=true` (and `filter=` forms `!@.field` / `== null`) matches
only documents where the field is missing (Mongo `{$exists: false}`) or SQL `NULL`.
This is the back-compatible behaviour and the one Part 6 arguably specifies.

Downstream consumers whose data model treats *missing*, *explicit `null`*, and *empty
array* as equivalent "no value" states can opt into `isnull-semantics: NULLISH`. Under
NULLISH:

- On Mongo `@Document` roots, `?attr.isnull=true` widens to match documents where the
  field is **missing OR explicitly `null`**. `?attr.isnotnull=true` is the exact
  complement. Empty-array matching (`[]`) is intentionally not applied on the plain
  find path — Spring Data's `QueryMapper` strips `$size` / typed-empty-list clauses
  during its post-serialisation pass — so callers that need the third state can add an
  explicit `filter=$[?(@.arr.length()==0)]` clause (see
  [`filter=` JSONPath grammar](#3-filter-jsonpath-grammar) below) or compose a
  repository-level `.size().eq(0)` predicate.
- On JPA `@Entity` roots the widening is skipped: SQL `IS NULL` already captures the
  only "no value" state for scalar columns, and applying the `NOT IN (NULL)` complement
  would poison `IS_NOT_NULL` to zero rows via SQL trilean UNKNOWN. NULLISH is therefore
  a functional no-op on JPA — the same SQL as `MISSING_ONLY`.

Set the mode application-wide via the property; there is no per-request override —
callers that need mixed semantics run the two `?attr.isnull=` styles as separate
requests or compose repository-level predicates directly.

#### Reserved parameter names

The following query parameter names are reserved for paging, sorting, field selection,
and filter control. The attribute filtering engine skips them automatically — they are
never treated as entity field filters:

`page`, `size`, `sort`, `offset`, `limit`, `fields`, `filter`,
`filter.combineWithAttributes`, `depth`, `expand`

`depth` and `expand` are the TMF-630 Part 2 dereferencing directives. The toolkit does
not implement reference expansion (that requires application-level data access), but it
reserves the names so a spec-compliant request is never misread as an attribute filter.

If your entity happens to have a field with one of these names (for example, a column
called `offset`), you can still filter by it using the explicit operator suffix form:

| Query           | Behaviour                                                                          |
| --------------- | ---------------------------------------------------------------------------------- |
| `offset=5`      | Reserved — interpreted as TMF-630 pagination offset, **not** as a filter           |
| `offset.eq=5`   | Attribute filter — matches records where the `offset` field equals `5`             |
| `offset.gte=3`  | Attribute filter — matches records where `offset >= 3`                             |

The bare form (`field=value`) is ambiguous for reserved names, and the library resolves
it in favour of the framework parameter. The explicit operator form (`field.op=value`)
always bypasses the reservation.

### 3) `filter=` JSONPath grammar

TMF-630 Part 6 defines a JSONPath grammar for a `filter=` query parameter that expresses
richer grouped conditions than the attribute-side operator suffixes allow. The toolkit
implements a **restricted subset** of Jayway JSONPath and translates it to the same
QueryDSL `Predicate` pipeline that attribute-side filters produce.

Jayway is used **solely** as a syntax validator (`JsonPath.compile()`); it is never
invoked to evaluate the expression against a result array at runtime.

#### Basic examples

```http
# All active persons
GET /api/persons?filter=$[?(@.sex == 'female')]

# Combined comparison
GET /api/persons?filter=$[?(@.birthdate > '1990-01-01' && @.surname != 'Smith')]

# Grouped OR
GET /api/persons?filter=$[?((@.sex == 'female') || (@.surname == 'Brown'))]

# Null check via unary negation (`!@.field`) — matches missing or null values
GET /api/persons?filter=$[?(!@.middleName)]
```

Supported operators inside `[?(...)]`: `==`, `!=`, `>`, `>=`, `<`, `<=`, `=~` (regex —
requires `regex.enabled=true`; on JPA roots the LIKE-expressible subset described under
the attribute operators, `400` outside it), `&&`, `||`, `!` (only as prefix on `@.field`).

String literals accept both `'...'` and `"..."` — the opening quote is the close
sentinel, so `'X"` does not terminate at the `"`. Number, boolean, and `null` literals
are also accepted.

#### Combining attribute filtering with `filter=`

Attribute query parameters and `filter=` are merged into a single predicate:

```http
GET /api/persons?sex.eq=female&filter=$[?(@.birthdate > '1990-01-01')]
```

Default merge is `AND`:

```
(sex == female) AND (birthdate > 1990-01-01)
```

Per-request override to `OR` via the reserved parameter `filter.combineWithAttributes`:

```http
GET /api/persons?sex.eq=female&filter=$[?(@.surname == 'Brown')]&filter.combineWithAttributes=OR
```

Effective logic:

```
(sex == female) OR (surname == Brown)
```

#### Sub-array correlation

Given a document with a nested array (typical TMF resource shape):

```json
{
  "externalReference": [
    { "name": "MARKET_ACCOUNT_ID", "id": "OPCO-ID-012" },
    { "name": "ORDER_REFERENCE",    "id": "OPCO-ORDER-012" }
  ]
}
```

To require the same array element to satisfy multiple conditions (Mongo `$elemMatch`
semantics), nest a `[?(...)]` on the array:

```http
GET /api/orders?filter=$[?(@.externalReference[?(@.name == 'ORDER_REFERENCE' && @.id == 'OPCO-ORDER-012')])]
```

The negative case — cross-element mismatch does **not** match:

```http
GET /api/orders?filter=$[?(@.externalReference[?(@.name == 'MARKET_ACCOUNT_ID' && @.id == 'OPCO-ORDER-012')])]
```

- **Mongo**: translated to `$elemMatch`, strict same-element semantics.
- **JPA (3.0.0)**: array-correlation works when the collection field is
  JOIN-mapped (`@OneToMany`, `@ManyToMany`, or `@ElementCollection`). The
  toolkit emits a correlated `EXISTS` subquery with same-element semantics
  matching Mongo's `$elemMatch`. Collections NOT annotated with one of those
  three (for example, `@JdbcTypeCode(SqlTypes.JSON)`-mapped lists stored as
  JSON columns) return `400 Bad Request` with a clear message naming the
  escape hatch — use a JSONB-backed entity or repository-level QueryDSL for
  the correlated predicate.

> **Warning — uncorrelated attribute-side matching:** using separate attribute
> parameters like `externalReference.name.eq=ORDER_REFERENCE&externalReference.id.eq=OPCO-ORDER-012`
> does **not** guarantee the two values come from the same array element. An object
> with `name=ORDER_REFERENCE` on one reference and `id=OPCO-ORDER-012` on a *different*
> reference would false-positive. Always use the nested `[?(...)]` form for correlated
> conditions on Mongo backends.

#### TMF-630 shorthand forms

Per TMF-630, the leading `$` / `$.` may be omitted from `filter=`. All three of these
match identically:

```http
GET /api/orders?filter=$[?(@.status == 'Pending')]
GET /api/orders?filter=[?(@.status == 'Pending')]
GET /api/orders?filter=$.[?(@.status == 'Pending')]
```

Sub-array correlation also supports the shorthand:

```http
GET /api/orders?filter=statusChange[?(@.status == 'Pending')]
GET /api/orders?filter=$.statusChange[?(@.status == 'Pending')]
```

Both rewrite internally to the canonical `$[?(@.statusChange[?(@.status == 'Pending')])]`.

#### Wildcard `[*]` as transparent projection

Canonical JSONPath uses `[*]` to project across array elements. Mongo's BSON
path-equality auto-projects implicitly, so the toolkit accepts both forms equivalently:

```http
GET /api/orders?filter=$[?(@.externalReference[*].name == 'ORDER_REFERENCE')]
GET /api/orders?filter=$[?(@.externalReference.name == 'ORDER_REFERENCE')]
```

Both match orders whose `externalReference` array has at least one element with
`name == 'ORDER_REFERENCE'`. The `[*]` is stripped at parse time; quoted string literals
containing `[*]` are preserved verbatim.

#### Positional index `[N]` (2.1.5, Mongo only)

TMF-630 Part 6 lists `[n]` — *"Selects the nth element from an array. Indexes are
0-based."* — as a JSONPath path operator. `filter=` accepts positional `[N]` inside
`@`-paths and resolves it as a dotted numeric hop (`productOrderItem[2].state` →
`productOrderItem.2.state`), which MongoDB resolves natively:

```http
# The 3rd (index 2) productOrderItem must be in 'completed' state
GET /api/productOrder?filter=$[?(@.productOrderItem[2].state == 'completed')]

# Multi-hop — a[0].b[1].c
GET /api/nested?filter=$[?(@.a[0].b[1].c == 'x')]
```

- **Mongo**: dotted numeric path resolved natively — no `$expr`, no aggregation stage.
  Out-of-range indices simply match nothing (Mongo-native no-match, not an error).
- **JPA**: rejected with `400 Bad Request`. Element-N indexing is not portable JPQL,
  and the toolkit does not silently fake it via a subquery.
- Allowlist is authored by JavaBean field name; `[N]` narrows the element, not the
  field, so an allowlist entry `externalReference.id` covers `externalReference[N].id`
  too.

#### `length()` on collection fields (2.1.5, both backends)

TMF-630 Part 6's Functions table lists `length()` returning Integer for an array.
`filter=` accepts `length() == N` on collection fields; both backends serialise it
through the standard QueryDSL `Ops.COL_SIZE` fast path (`SIZE(coll)=N` on JPA,
`{field: {$size: N}}` on Mongo). This closes the *"exists but is empty"* gap named in
the 2.1.4 CHANGELOG for `isnull-semantics: NULLISH`, which deliberately excludes empty
arrays:

```http
# "tags exists but is empty"
GET /api/persons?filter=$[?(@.tags.length() == 0)]

# "externalReference has exactly 3 elements"
GET /api/persons?filter=$[?(@.externalReference.length() == 3)]

# Combining length with attribute filter
GET /api/persons?filter=$[?(@.externalReference.length() == 0 || @.name == 'x')]
```

Deliberately narrow scope in 2.1.5 — all rejections return `400 Bad Request` with a
specific message:

- **`==` only.** `length() > 0` and every other comparator are rejected
  (*"length() supports only == comparison; use [?(...)] for non-empty checks"*).
  Cross-backend consistency: Mongo cannot express `>` / `<` on `$size` without raw
  `$expr` emission through package-private Spring Data internals, and shipping a URL
  grammar that works on JPA but 400s on Mongo would be a bug factory.
- **Collections only.** `length()` on a String, object, or scalar field is rejected
  (*"length() is supported only on collection fields"*). TMF-630 Part 6 defines
  `length()` for arrays; string/object length are out of the normative spec.
- **Non-negative integer literal.** `length() == 'x'`, `length() == null`,
  `length() == -1` all return `400`.

Escape hatches for the excluded cases:

- Non-empty check: existing array-match `$[?(@.arr[?(@.id)])]`.
- String-length approximation: existing regex `$[?(@.name =~ /^.{5,}$/)]`.
- Repository-level QueryDSL for anything else: `entity.tags.size().gt(5)` on JPA;
  `Criteria.where(...)` on Mongo.

#### What `filter=` does NOT support (rejected with 400)

- `IN` / `NIN` (use attribute-level `.in` / `.nin` operators instead)
- `SIZE`, `EMPTY`, `CONTAINS` (Jayway-specific — use `length()==N` for empty checks,
  array-match for containment)
- Bare exists check (`$[?(@.field)]`)
- Recursive descent operator (`..`)
- Functions other than `length()` (e.g. `count()`, `min()`, `max()`)
- `length()` outside the `== N` on collection-field scope (see above)
- Script expressions `[(expression)]`

For anything the restricted subset doesn't cover, either use the attribute-side operators
(`.regex`, `.in`, `.isnull`, `.between`, …) or write repository-level QueryDSL directly.

**On JSONB** (`tmf630-toolkit-jsonb`), these are refused with 400 too: `IN` / `NIN` and the
other Jayway words, a bare exists check, recursive descent, functions PostgreSQL's jsonpath does
not have (`count()`, `min()`, `max()`, …), `length()` other than `== N`, and script expressions.
Since 3.6.0; before, most of them failed with a 500. **PostgreSQL's own jsonpath is accepted on
JSONB as an extension** that the Mongo and JPA terminals refuse with 400. That covers
`exists(…)`, the item methods (`.type()`, `.size()`, `.double()`, `.datetime()`, `.keyvalue()`,
…), `like_regex`, `starts with`, arithmetic, `$` references and a negated group `!(…)`. A filter
written with them works on JSONB only.

### 4) Paging, sorting, and response headers

Every list endpoint served through the toolkit accepts three families of query
parameters:

| Family        | Parameters                                                                     |
| ------------- | ------------------------------------------------------------------------------ |
| **Paging**    | `offset` (default `0`) and `limit` (default `50`, capped at `500`)             |
| **Sorting**   | `sort=<field>` or `sort=+<field>` (asc) / `sort=-<field>` (desc); comma-separated multi-field |
| **Fields**    | `fields=id,name,...` — see [section 5](#5-field-selection-with-tmf630response)  |

#### Paging examples

```http
GET /api/persons?offset=0&limit=2
GET /api/persons?offset=2&limit=2
GET /api/persons?offset=0&limit=10&sort=-surname,+name
```

If `offset` is missing it defaults to `0`. If `limit` is missing the server applies
`opentmf.tmf630.paging.default-limit` (default `50`, cap `500`).

#### Sorting grammar

- `+field` or `field` — ascending
- `-field` — descending
- Multi-field via commas: `sort=-surname,+name` sorts by surname desc, then name asc
- Dotted nested paths: `sort=address.city` (subject to `allow-nested-sort-properties`)

For services that need to sort by a value taken from a specific element of an embedded
array (TMF "characteristics" pattern), the optional `tmf630-toolkit-mongo-aggregation`
module adds two additional sort grammars on top of the plain form. See
[**section 12) Correlated sort (MongoDB)**](#12-correlated-sort-mongodb).

#### Unknown sort keys (3.2.0)

When the handler binds a **filter root** — a `@QuerydslPredicate(root = X)` or
`@Tmf630JsonbFilter(root = X)` parameter — every **plain** sort key is checked against `X`
with the same field resolver the filter grammar uses: if you can filter on it, you can sort
on it. A key `X` does not declare answers `400` (*"Unknown sort property: `<key>`"*), on JPA,
Mongo and JSONB alike. The root is found on an API interface parameter as well as on the
implementing method.

- The check runs **after** the `allow-nested-sort-properties` and `sort-allowlist` gates,
  which keep their own messages; nested keys are resolved through the root's field types.
- A key must name a declared **field** of the root (or of a superclass). A getter-only
  property that Spring Data would accept is rejected.
- Correlated terms (`field[key=value].leaf`, JsonPath) are not part of this check — their
  executors validate them as before.

**Handlers without a filter root are NOT checked.** There is no root to check against, and
3.2.0 leaves them exactly as they were: an unknown key still fails inside Spring Data on JPA
(a `PropertyReferenceException`, i.e. a `500` through a service's catch-all handler), and
Mongo and the JSONB executor still ignore it. So 3.2.0 does not make every unknown sort key a
`400` — only those on handlers that bind a filter root. Give a handler a filter-root parameter
if its sort keys should be validated.

The check is contributed by the attribute-filtering autoconfiguration as a
`TmfSortKeyValidator` bean. Declare your own (for example `TmfSortKeyValidator.NONE`) to opt
out; register a `Tmf630FilterRootLocator` bean to let a further filter binding name the root.

#### Response headers

Every paged response emitted through `@Tmf630Response` (or `Tmf630Util.tmfPage(Page)`)
carries these headers:

| Header                    | Purpose                                                                          | Example                                     |
| ------------------------- | -------------------------------------------------------------------------------- | ------------------------------------------- |
| `X-Total-Count`           | Total number of matching resources (TMF-630 Part 1 §1.9 / §4.5)                  | `X-Total-Count: 200`                        |
| `X-Result-Count`          | Number of resources in this response body                                        | `X-Result-Count: 10`                        |
| `Content-Range`           | RFC 7233 `items` unit range, or `items */N` when unsatisfiable                   | `Content-Range: items 1-10/200`             |
| `Link` (**2.1.5**)        | RFC 8288 pagination navigation — `first`, `prev`, `next`, `last`                 | `Link: <...offset=0...>; rel="first", <...>; rel="next", <...>; rel="last"` |

`Link` header details:

- Always includes `first` and `last` when the result set is non-empty.
- Omits `prev` when `offset == 0`.
- Omits `next` when `offset + limit >= total` (i.e. on the last page).
- All URIs preserve unrelated query parameters (`sort=`, `filter=`, `status=` etc.); only
  `offset` is rewritten.
- Silent no-op when called outside a request context (unit tests calling
  `Tmf630Util.tmfPage(page)` directly).
- **Bounded (3.3.0).** The links echo the request's query string up to four times, so one
  long value multiplies into a header that can exceed the container's response-header
  buffer (8 KB on Tomcat), and the container then fails the whole response. The header is
  therefore **omitted** when any single query-parameter value is longer than
  `opentmf.tmf630.paging.link.max-param-value-length` (default `256`) or the assembled
  header would be longer than `opentmf.tmf630.paging.link.max-length` (default `2048`).
  Nothing else changes: `X-Total-Count`, `X-Result-Count`, `Content-Range` and the status
  are still emitted. A value is never dropped or truncated inside a link — a `next` that
  drops a filter walks a different result set, and a truncated `fields=` is rejected by the
  target — so omission is the one bounded behaviour that is never wrong. The decision is
  logged at `DEBUG` under `org.opentmf.query.tmf630.util.Tmf630Util`.
- **Clients must treat `Link` as optional.** TMF-630 Part 1 §4.5.1 makes `X-Total-Count`
  a MUST and the navigation links a SHOULD: when `Link` is absent, page by `offset` /
  `limit` against `X-Total-Count`. Adopters whose legitimate `fields=` lists exceed 256
  characters raise the cap rather than lose the header.

Example of the full paged-response header set:

```http
GET /api/persons?offset=20&limit=10&status=active

HTTP/1.1 206 Partial Content
Content-Type: application/json
X-Total-Count: 50
X-Result-Count: 10
Content-Range: items 21-30/50
Link: <https://host/api/persons?status=active&offset=0&limit=10>; rel="first",
      <https://host/api/persons?status=active&offset=10&limit=10>; rel="prev",
      <https://host/api/persons?status=active&offset=30&limit=10>; rel="next",
      <https://host/api/persons?status=active&offset=40&limit=10>; rel="last"
```

#### Status codes: 200 vs 206 vs 416

Per TMF-630 Part 1 §4.5.1:

| Status                          | When                                                                                     |
| ------------------------------- | ---------------------------------------------------------------------------------------- |
| `200 OK`                        | Full result set fits in the requested page (or the collection is empty)                  |
| `206 Partial Content`           | Requested page is a proper subset — pagination is in effect                              |
| `416 Requested Range Not Satisfiable` | `offset` is past the end of the result set (i.e. `offset >= total` and `total > 0`) |

The `416` response also carries `Content-Range: items */N` (unsatisfied-range convention
per RFC 7233) and a TMF error body — see [section 9](#9-error-response-shapes).

### 5) Field selection with `@Tmf630Response`

`@Tmf630Response` is a class-level or method-level annotation on Spring MVC handlers.
When present, the toolkit's `ResponseBodyAdvice`:

1. Reads the `fields=` query parameter and, if present, projects the response body down
   to the requested fields (JavaBean-getter introspection, no Jackson dependency).
2. For handlers returning `Page<T>`, unwraps the page content, sets the correct status
   (`200`/`206`/`416`), and emits `X-Total-Count`, `X-Result-Count`, `Content-Range`,
   and `Link` headers.
3. Always includes `id` and `href` in partial representations, per TMF-630 Part 1 §4.3,
   whether requested or not. Types without `id`/`href` are unaffected.
4. Supports the special value `fields=none` — returns only `id` and `href` (per §4.3).

Minimal example:

```java
@RestController
@RequestMapping("/api/persons")
class PersonController {

  private final PersonRepository repository;

  PersonController(PersonRepository repository) {
    this.repository = repository;
  }

  @GetMapping
  @Tmf630Response
  Page<Person> search(
      @QuerydslPredicate(root = Person.class) Predicate predicate,
      Pageable pageable) {
    return repository.findAll(predicate, pageable);
  }
}
```

That's all the code required. Filtering, paging, sorting, `fields=` selection, headers,
and status differentiation are all handled automatically.

#### The `depth` attribute

`@Tmf630Response(depth = N)` overrides the global default for how aggressively named
complex fields are expanded:

| depth   | Meaning                                                                                     |
| ------- | ------------------------------------------------------------------------------------------- |
| `0`     | Named field is passed to Jackson as-is (all getters called — **risk of JPA lazy-load**)     |
| `1` (default) | Only direct scalar sub-fields of the named complex field are included                 |
| `2`     | First-level complex sub-fields are also expanded; their sub-fields are not                  |

Resolution order: **method-level `depth`** → **class-level `depth`** →
**`opentmf.tmf630.field-selection.default-depth`** (defaults to `1`).

```java
@GetMapping("/persons")
@Tmf630Response(depth = 2)    // expand complex fields 2 levels deep for this endpoint
Page<Person> list(Pageable pageable) { ... }

@GetMapping("/orders")
@Tmf630Response(depth = 1)    // only top-level scalar fields of any selected complex field
Page<Order> orders(Pageable pageable) { ... }

@GetMapping("/simple")
@Tmf630Response               // inherits opentmf.tmf630.field-selection.default-depth
Page<Simple> simple(Pageable pageable) { ... }
```

Explicit dot-paths in `fields=` (e.g. `fields=address.country.code`) always resolve
regardless of `depth`.

**Cyclic type graphs** — types with self-referential fields (`Person.friend: Person`)
are safe at any `depth`. The recursive walk tracks visited types on the current stack
and stops expanding when it would re-enter a type it's already resolving. The
cyclically-referenced field still appears in the output as a scalar placeholder rather
than being dropped entirely.

#### Examples

`fields=none` — identity fields only:

```http
GET /api/persons/1?fields=none

HTTP/1.1 200 OK
{ "id": 1, "href": "/api/persons/1" }
```

`fields=id,name,birthdate` — explicit scalar selection:

```http
GET /api/persons/1?fields=id,name,birthdate

HTTP/1.1 200 OK
{ "id": 1, "href": "/api/persons/1", "name": "Alice", "birthdate": "1992-05-10" }
```

Nested dot-path — always resolves regardless of `depth`:

```http
GET /api/persons/1?fields=id,address.city,address.country.code
```

#### Manual field selection (`FieldSelectionUtil`)

For single-object endpoints or when you need manual control over the response shape,
`FieldSelectionUtil` (package `org.opentmf.query.commons.fieldselection`) can be called
directly:

```java
@GetMapping("/{id}")
ResponseEntity<Map<String, Object>> getById(
    @PathVariable Long id,
    @RequestParam(required = false) String fields) {
  Person person = repository.findById(id).orElseThrow();
  Map<String, Object> payload =
      (fields == null || fields.isBlank())
          ? FieldSelectionUtil.fieldsToMap(person)
          : FieldSelectionUtil.fieldsToMap(person, fields);
  return ResponseEntity.ok(payload);
}
```

### 6) Controller usage — three levels

There are three ways to wire TMF-630 responses, from most transparent to most manual.

#### Level 1: Fully transparent — `@Tmf630Response` on a `Page<T>` return (recommended)

```java
@RestController
@RequestMapping("/api/persons")
class PersonController {

  private final PersonRepository repository;

  PersonController(PersonRepository repository) {
    this.repository = repository;
  }

  @GetMapping
  @Tmf630Response
  Page<Person> search(
      @QuerydslPredicate(root = Person.class) Predicate predicate,
      Pageable pageable) {
    return repository.findAll(predicate, pageable);
  }
}
```

The library does everything: resolves the HTTP status (`200`/`206`/`416`), adds
`Content-Range` / `X-Total-Count` / `X-Result-Count` / `Link` headers, serialises page
content as a JSON array, and transparently applies `fields=` selection when the query
parameter is present.

#### Level 2: Manual paging, transparent field selection

```java
@GetMapping
@Tmf630Response
ResponseEntity<List<Person>> search(
    @QuerydslPredicate(root = Person.class) Predicate predicate,
    Pageable pageable) {
  Page<Person> page = repository.findAll(predicate, pageable);
  return Tmf630Util.tmfPage(page);
}
```

`Tmf630Util.tmfPage(page)` handles status and headers (including `Link`). The
`@Tmf630Response` annotation enables automatic `fields=` selection without any extra
parameter or code.

#### Level 3: Fully manual (no annotation needed)

```java
@GetMapping
ResponseEntity<List<Person>> search(
    @QuerydslPredicate(root = Person.class) Predicate predicate,
    Pageable pageable,
    @RequestParam(required = false) String fields) {
  Page<Person> page = repository.findAll(predicate, pageable);
  if (fields != null) {
    return Tmf630Util.tmfPage(page, fields);
  }
  return Tmf630Util.tmfPage(page);
}
```

Full control over every step. `Tmf630Util.tmfPage(page, fields)` returns
`ResponseEntity<List<Map<String, Object>>>` with field selection pre-applied.

### 7) Combining predicates with path variables

The toolkit builds a `Predicate` exclusively from query parameters. Path variables (like
`{id}`) are **not** included — combining them with the generated predicate is the
developer's responsibility.

This is common for sub-resource endpoints such as `GET /master/{id}/children`:

```java
@RestController
@RequestMapping("/api/masters/{masterId}/children")
class ChildController {

  private final ChildRepository repository;

  ChildController(ChildRepository repository) {
    this.repository = repository;
  }

  @GetMapping
  @Tmf630Response
  Page<Child> search(
      @PathVariable Long masterId,
      @QuerydslPredicate(root = Child.class) Predicate predicate,
      Pageable pageable) {
    Predicate combined = QChild.child.master.id.eq(masterId).and(predicate);
    return repository.findAll(combined, pageable);
  }
}
```

- `predicate` contains everything parsed from query parameters (attribute filters,
  `filter=`, etc.).
- The developer wraps it with the parent-scoping condition using standard QueryDSL.
- The final where clause is: `master.id = :masterId AND (query-param filters)`.

This separation is intentional — the library stays focused on query-string parsing and
does not make assumptions about URL structure or entity relationships.

#### Non-entity query parameters beside the filter — `@Tmf630PassThrough` (3.2.0)

Query parameters are a different matter: the filter resolvers read the **whole** query
string. Every parameter except the TMF-630 reserved names (`offset`, `limit`, `sort`,
`fields`, `page`, `size`, `depth`, `expand`, `filter`, `filter.combineWithAttributes`) is
parsed as an attribute filter, and under `on-unknown-field: REJECT` a name that is not a
property of the root answers `400` — declaring a `@RequestParam` for it does not change
that. When a handler needs a selector that is not an entity property (a mandatory
branch/tag `version`, a derived `state`), name it on the handler:

```java
@GetMapping("/use-cases")
@Tmf630Response
@Tmf630PassThrough({"version"})
Page<UseCase> list(
    @RequestParam(name = "version") String version,
    @QuerydslPredicate(root = UseCase.class) Predicate predicate,
    Pageable pageable) {
  return repository.findAll(QUseCase.useCase.catalogVersion.eq(version).and(predicate), pageable);
}
```

- Honoured by both filter terminals — `@QuerydslPredicate` and `@Tmf630JsonbFilter` — and
  found on an API interface method as well as on the implementing method.
- **Exact names only.** `?version=` is passed through; `?version.eq=` is still parsed as a
  filter key.
- **It loosens nothing else.** Every other unknown name on the same request is still
  rejected under `REJECT`.
- A passed-through name that is also an entity property is no longer filterable on that
  handler — naming it is an explicit choice. Naming `filter` / `filter.combineWithAttributes`
  hands those to the handler too.
- There is deliberately no global or property-based equivalent. Prefer this over
  `on-unknown-field: IGNORE`, which silences every typo on every endpoint of the service.

### 8) Value types — dates, datetimes, enums

The library uses Spring's `DefaultFormattingConversionService` to parse query parameter
values into their Java target types.

#### Date and datetime formats

All `java.time` types use strict ISO-8601 format by default:

| Java type       | Accepted format                     | Example query                                                     |
| --------------- | ----------------------------------- | ----------------------------------------------------------------- |
| `LocalDate`     | `yyyy-MM-dd`                        | `birthdate.gt=1990-06-15`                                         |
| `LocalTime`     | `HH:mm:ss[.SSS]`                    | `startTime.gte=14:30:00`                                          |
| `LocalDateTime` | `yyyy-MM-dd'T'HH:mm:ss[.SSS]`       | `createdAt.lt=2024-01-15T14:30:00`                                |
| `OffsetDateTime`| `yyyy-MM-dd'T'HH:mm:ssXXX`          | `updatedAt.gte=2024-01-15T14:30:00+03:00`                         |
| `ZonedDateTime` | `yyyy-MM-dd'T'HH:mm:ssXXX'['VV']'`  | `scheduledAt.lt=2024-01-15T14:30:00+03:00[Europe/Istanbul]`       |
| `Instant`       | `yyyy-MM-dd'T'HH:mm:ssX` (UTC)      | `timestamp.gte=2024-01-15T11:30:00Z`                              |

> Fractional seconds (`[.SSS]`) are optional for `LocalTime` and `LocalDateTime`.

**`@DateTimeFormat` annotations on the entity are NOT respected.** The library converts
by Java type, not by inspecting field annotations. If your field is annotated
`@DateTimeFormat(pattern = "dd/MM/yyyy") LocalDate birthdate`, the library still expects
`yyyy-MM-dd` in the query string. The `@DateTimeFormat` pattern only affects Spring
MVC's own binding (form fields, `@RequestParam`).

**Customising the accepted format.** The `ValueConverter` bean is registered with
`@ConditionalOnMissingBean`, so you can override it in a `@Configuration` class:

```java
@Configuration
public class MyConversionConfig {

  // Option A: share the application ConversionService
  @Bean
  public ValueConverter tmf630ValueConverter(ConversionService conversionService) {
    return new ValueConverter(conversionService);
  }

  // Option B: register an additional formatter for a specific type
  @Bean
  public ValueConverter tmf630ValueConverter() {
    DefaultFormattingConversionService svc = new DefaultFormattingConversionService();
    svc.addConverter(String.class, LocalDate.class,
        s -> LocalDate.parse(s, DateTimeFormatter.ofPattern("dd/MM/yyyy")));
    return new ValueConverter(svc);
  }
}
```

#### Enum resolution

When a query parameter targets an enum field, the library resolves the string value in
this order:

1. **Custom factory methods** — the library scans the enum class for `public static`
   methods that accept a single `String` parameter and return the enum type itself
   (excluding `valueOf`). The first non-null result wins. Exceptions from factory
   methods are silently swallowed so a partial match doesn't block the fallback.
2. **Standard `Enum.valueOf`** — exact, case-sensitive.
3. **Error** — if all attempts fail, `400 Bad Request`.

**Plain enum (no factory method):**

```java
public enum Status { NEW, DONE, FAILED }
```

| Query                             | Result                                        |
| --------------------------------- | --------------------------------------------- |
| `status=NEW`                      | matches `Status.NEW`                          |
| `status=new`                      | `400 Bad Request` (case-sensitive)            |
| `status.in=NEW&status.in=DONE`    | matches `Status.NEW` or `Status.DONE`         |

**Enum with a case-insensitive factory:**

```java
public enum Status {
  NEW, DONE, FAILED;

  public static Status initFrom(String value) {
    return valueOf(value.toUpperCase());
  }
}
```

| Query           | Result                                                  |
| --------------- | ------------------------------------------------------- |
| `status=new`    | matches `Status.NEW` via `initFrom`                     |
| `status=Done`   | matches `Status.DONE` via `initFrom`                    |
| `status=FAILED` | matches `Status.FAILED` (either factory or `valueOf`)   |

**Enum with multiple factory methods:**

```java
public enum Status {
  NEW, DONE, FAILED;

  public static Status fromAlias(String value) {
    if ("nuevo".equalsIgnoreCase(value)) return NEW;
    throw new IllegalArgumentException("Unknown alias: " + value);
  }

  public static Status fromLower(String value) {
    return valueOf(value.toUpperCase());
  }
}
```

| Query           | Result                                                          |
| --------------- | --------------------------------------------------------------- |
| `status=nuevo`  | matches `Status.NEW` via `fromAlias`                            |
| `status=done`   | matches `Status.DONE` via `fromLower`                           |
| `status=FAILED` | matches `Status.FAILED` via `fromLower` or `valueOf` fallback   |
| `status=bogus`  | `400 Bad Request` (all methods and `valueOf` fail)              |

Factory methods are discovered once per enum type and cached.

### 9) Error response shapes

The toolkit produces a **single, uniform TMF-630 error body** for every query-parameter
validation failure it owns. Consumers can deserialise every error path (`filter=`,
`sort=`/`offset=`/`limit=`, `fields=`, oversize query parameters, range, and the
response-header overflow recovery) into the same `ErrorMessage` type.

#### The TMF `ErrorMessage` body (TMF-630 Part 1 §3.4)

```json
{
  "code": "400",
  "status": "Bad Request",
  "reason": "Invalid filter parameter.",
  "message": "Field \"birthdate\" (LocalDate) could not be parsed from value \"15/06/1990\". Expected format: yyyy-MM-dd, example: 1990-06-15"
}
```

- **Mandatory**: `code`, `reason`.
- **Optional (2.1.5)**: `status`, `message`, `referenceError`, `@type`,
  `@schemaLocation`. All optional fields are omitted from the JSON body when `null`
  (Jackson `@JsonInclude(NON_NULL)`).

#### `filter=` errors → 400

`Tmf630FilteringExceptionHandler` catches `TmfFilteringException` from the JSONPath
parser, the attribute-side operator parser, and value coercion. Every such error surfaces
with:

```json
{
  "code": "400",
  "status": "Bad Request",
  "reason": "Invalid filter parameter.",
  "message": "<parser-specific detail>"
}
```

The handler is registered at `@Order(Ordered.HIGHEST_PRECEDENCE)` so it takes precedence
over any catch-all `@ExceptionHandler(Exception.class)` in the consuming application —
this prevents the common integration problem where a generic 500 handler intercepts the
error.

> **Consuming service note:** if you still see `500` after upgrading, verify that no
> framework-level component (API gateway, Sentry integration, custom
> `HandlerExceptionResolver`) strips the response before it reaches the client.

#### `sort=` / `offset=` / `limit=` errors → 400 (added in 2.1.5)

Before 2.1.5, sort/paging parameter errors fell through to Spring's default 400
translator, producing a non-TMF body. Since 2.1.5, `TmfPagingException` (extends
`IllegalArgumentException` for backward compatibility) is thrown by `TmfSortParser` and
the two `TmfPageableHandlerMethodArgumentResolver` variants, and the new
`Tmf630PagingExceptionHandler` maps it to:

```json
{
  "code": "400",
  "status": "Bad Request",
  "reason": "Invalid sort or paging parameter.",
  "message": "Sort property is not allowed: secret"
}
```

Examples that produce this body:

- `?sort=someRandomField` with an allowlist that doesn't include it →
  *"Sort property is not allowed: someRandomField"*
- `?sort=nested.field` with `allow-nested-sort-properties=false` →
  *"Nested sort properties are not allowed: nested.field"*
- `?offset=-1` → *"offset must be >= 0"*
- `?offset=notANumber` → *"offset must be numeric"*
- `?limit=0` or `?limit=-5` → *"limit must be > 0"*

#### Oversize query parameter → 400, oversize query string → 414 (added in 3.3.0)

`Tmf630QueryLimitsInterceptor` measures the raw query string **before any handler,
argument resolver or response advice runs**, so an oversize value never reaches anything
that could echo it. `Tmf630QueryLimitExceptionHandler` maps the rejection to:

```json
{
  "code": "400",
  "status": "Bad Request",
  "reason": "Query parameter too long.",
  "message": "Query parameter 'fields' is 2100 characters long; the limit is 2048."
}
```

```json
{
  "code": "414",
  "status": "URI Too Long",
  "reason": "Query string too long.",
  "message": "Query string is 5000 characters long; the limit is 4096."
}
```

Limits and the master switch are under `opentmf.tmf630.query-limits.*` — see
[Query-limit properties](#query-limit-properties-330).

#### Undeclared query parameter → 400 (added in 3.5.0)

Under `opentmf.tmf630.undeclared-query-params.on-undeclared: REJECT`, a read carrying a
query parameter its handler does not declare is refused before the handler runs.
`Tmf630UndeclaredQueryParameterExceptionHandler` answers:

```json
{
  "code": "400",
  "status": "Bad Request",
  "reason": "Unknown query parameter.",
  "message": "unknown query parameter 'variantKey' — GET /templates/content takes only docId, lang, variant"
}
```

The exception is a `ServletRequestBindingException`. With
`exception-handler.enabled: false`, the service's own `ProblemDetail` handler renders it
instead, with that message as `detail`. See
[handbook §17](#17-undeclared-query-parameters-350).

#### Response headers too large → 500 (added in 3.3.0)

If the response headers still do not fit the container's buffer — an adopter-added
header, or the `Link` budget raised past what the buffer allows — Tomcat throws
`HeadersTooLargeException` while committing. Before 3.3.0 the application's catch-all
`@ExceptionHandler` then wrote its error entity into the same oversized header set,
failed the same way, and the client saw a `500` with an empty body (`0`) and a closed
connection. `Tmf630HeadersTooLargeRecoveryResolver` now runs first, logs at `WARN` which
header overflowed, resets the response and answers itself:

```json
{
  "code": "500",
  "status": "Internal Server Error",
  "reason": "Response headers too large.",
  "message": "The response headers exceeded the server's header buffer; the server log names the header that overflowed."
}
```

It answers itself rather than deferring to the application's handlers because Tomcat
leaves the output filter of the failed attempt active after `reset()`; a body written
without a `Content-Length` is the only shape it then frames correctly. When the failed
attempt already had a `Content-Length` or `Content-Encoding`, the `500` is sent without a
body.

#### Range not satisfiable → 416

When `offset` is past the end of the result set, `Tmf630RangeExceptionHandler` returns:

```http
HTTP/1.1 416 Requested Range Not Satisfiable
Content-Range: items */7
X-Total-Count: 7
X-Result-Count: 0
```

```json
{
  "code": "416",
  "status": "Requested Range Not Satisfiable",
  "reason": "Requested offset is outside the available range.",
  "message": "Requested offset 99 does not overlap with existing items. Valid offsets are between 0 and 6."
}
```

The `Content-Range: items */N` header follows RFC 7233 (unsatisfied range convention).
Consumers that want to skip trial-and-error can pre-check `X-Total-Count` from a prior
response.

#### `fields=` errors

Two distinct paths, deliberately treated differently:

- **Unknown field name in the request** (`fields=nonExistentProperty` on a type that
  doesn't expose that property) — silently skipped. No error. The response contains
  whatever fields DID resolve, plus the mandatory `id`/`href` per TMF-630 Part 1 §4.3.
  This is the spec-defensible behaviour ("unknown fields don't error"); the request
  isn't malformed, the field just doesn't exist on this type.
- **Reflection catastrophe inside `FieldSelectionUtil`** (`Introspector.getBeanInfo`
  refuses a class, a `PropertyDescriptor` can't be constructed for a record component,
  a getter blows up in `invoke`) — surfaced as `TmfFieldSelectionInternalException`
  and mapped to `500 Internal Server Error` with the same TMF `ErrorMessage` body
  shape as the other handlers. These are genuine server-side type-integrity failures,
  not bad client input, so a 500 is semantically correct.

Example 500 body:

```json
{
  "code": "500",
  "status": "Internal Server Error",
  "reason": "Field selection failed due to an internal reflection error.",
  "message": "Error getting properties of class com.example.Broken"
}
```

If you see this in production, the fix is almost always on the entity side — a broken
getter, a JavaBean spec violation, or a class that fails introspection. Log the full
stack from the `TmfFieldSelectionInternalException` cause for details.

### 10) Avoiding JPA lazy-load cascades

When no `fields=` parameter is present, the toolkit returns `page.getContent()` as-is.
Jackson then serialises the raw JPA entity objects and calls **every getter**, including
any `@OneToMany` / `@ManyToOne` lazy associations. Depending on whether the JPA session
is still open, this either triggers N+1 queries or throws `LazyInitializationException`.

The following patterns prevent this, ordered from best to most pragmatic.

**Pattern A — Return a DTO from the repository (strongly recommended)**

The cleanest solution: your Spring Data query returns a flat DTO that contains only the
fields you need. Lazy associations do not exist on the DTO, so there is nothing to load.

```java
// DTO — no JPA associations, no lazy fields
public record PersonDto(Long id, String name, String birthdate) {}

// Repository — only fetch what you need
@Query("SELECT new com.example.PersonDto(p.id, p.name, p.birthdate) FROM Person p")
Page<PersonDto> search(Predicate predicate, Pageable pageable);

// Controller — safe to use with or without fields=
@GetMapping("/persons")
@Tmf630Response
Page<PersonDto> list(
    @QuerydslPredicate(root = Person.class) Predicate predicate,
    Pageable pageable) {
  return repo.search(predicate, pageable);
}
```

Because `PersonDto` is a plain record with no associations, serialisation is always
safe. The `@Tmf630Response` advice still applies `fields=` selection on top if the
client requests it.

**Pattern B — Use `fields=` with only scalar field names**

When the client sends `fields=id,name,birthdate` and none of those names resolve to a
lazy association, `FieldSelectionUtil` at `depth=1` (the default) maps only scalar
properties. The raw entity POJO is never passed to Jackson — instead Jackson receives
a plain `Map` — so `getAddress()`, `getChildren()`, etc. are never called.

> **Rule of thumb:** only lazy-load risk arises when a field name in `fields=` refers to
> a complex JPA association. Scalar fields (`String`, `Long`, `LocalDate`, enums, …) are
> always safe.

**Pattern C — Fetch the association explicitly when you need it**

If you genuinely need a nested object in the response, use `@EntityGraph` or `JOIN FETCH`
so the association is loaded in a single query:

```java
@EntityGraph(attributePaths = {"address"})
Page<Person> findAll(Predicate predicate, Pageable pageable);
```

Then the client sends `fields=id,name,address`. With `depth=1` (the default), the
library maps only the scalar sub-fields of `address` (e.g. `city`, `zip`), never
touching `address.states` or other deeper associations. To go one level deeper for a
specific endpoint, annotate it with `@Tmf630Response(depth = 2)`.

**Patterns to avoid**

| Pattern | Problem |
| --- | --- |
| OSIV enabled (Spring Boot default `spring.jpa.open-in-view=true`) | Session stays open for the entire HTTP request; lazy loads silently succeed but produce hidden N+1 queries |
| `@Transactional` on a controller method | Same hidden N+1 risk, slightly narrower scope |
| `@Tmf630Response(depth = 0)` with no `fields=` | Raw entity handed to Jackson; every getter called; full object graph loaded |

> **Recommendation for new projects:** set `spring.jpa.open-in-view=false` in
> `application.yml` and use Pattern A (DTOs) for all list endpoints. This makes
> lazy-load issues surface at development time as `LazyInitializationException` rather
> than silently degrading performance in production.

### 11) Full combined scenario

All major capabilities in one flow — filter + paging + sorting + field selection +
range statuses + Link header:

```java
@RestController
@RequestMapping("/api/persons")
class PersonCombinedController {

  private final PersonRepository repository;

  PersonCombinedController(PersonRepository repository) {
    this.repository = repository;
  }

  @GetMapping
  @Tmf630Response
  Page<Person> search(
      @QuerydslPredicate(root = Person.class) Predicate predicate,
      Pageable pageable) {
    return repository.findAll(predicate, pageable);
  }
}
```

#### Example A: second page + sort by birthdate desc + selected fields + filters

```http
GET /api/persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=2&limit=2&fields=id,name,birthdate
```

- filters to `birthdate > 1990-01-01 AND sex == female`
- sorts by `birthdate` descending
- returns the second page slice (`offset=2`, `limit=2`)
- returns only `id`, `name`, `birthdate` (plus `href` if the type exposes it)

```http
HTTP/1.1 206 Partial Content
Content-Type: application/json
Content-Range: items 3-4/7
X-Total-Count: 7
X-Result-Count: 2
Link: <.../persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=0&limit=2&fields=id,name,birthdate>; rel="first",
      <.../persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=0&limit=2&fields=id,name,birthdate>; rel="prev",
      <.../persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=4&limit=2&fields=id,name,birthdate>; rel="next",
      <.../persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=6&limit=2&fields=id,name,birthdate>; rel="last"
```

```json
[
  { "id": 5, "name": "Eva",   "birthdate": "1998-04-05" },
  { "id": 10, "name": "Julia", "birthdate": "1996-06-11" }
]
```

#### Example B: requested range is not satisfiable (416)

```http
GET /api/persons?birthdate.gt=1990-01-01&sex.eq=female&sort=-birthdate&offset=99&limit=2

HTTP/1.1 416 Requested Range Not Satisfiable
Content-Type: application/json
Content-Range: items */7
X-Total-Count: 7
X-Result-Count: 0
```

```json
{
  "code": "416",
  "status": "Requested Range Not Satisfiable",
  "reason": "Requested offset is outside the available range.",
  "message": "Requested offset 99 does not overlap with existing items. Valid offsets are between 0 and 6."
}
```

#### Example C: 206 Partial Content (partial page, not an error)

```http
GET /api/persons?sort=-birthdate&offset=0&limit=3

HTTP/1.1 206 Partial Content
Content-Type: application/json
Content-Range: items 1-3/10
X-Total-Count: 10
X-Result-Count: 3
Link: <.../persons?sort=-birthdate&offset=0&limit=3>; rel="first",
      <.../persons?sort=-birthdate&offset=3&limit=3>; rel="next",
      <.../persons?sort=-birthdate&offset=9&limit=3>; rel="last"
```

```json
[
  { "id": 7, "name": "Grace", "surname": "Miller", "birthdate": "2003-07-30", "sex": "female" },
  { "id": 3, "name": "Carol", "surname": "Doe",    "birthdate": "2001-01-17", "sex": "female" },
  { "id": 5, "name": "Eva",   "surname": "Stone",  "birthdate": "1998-04-05", "sex": "female" }
]
```

`206` here means "the request is successful and returns only part of the full result
set." Note the absence of `rel="prev"` in the `Link` header on this first page.

#### Example D: combined attribute + JSONPath filter

```http
GET /api/persons?sex.eq=female&filter=$[?(@.birthdate > '1995-01-01' && @.surname != 'Doe')]&sort=-birthdate&limit=5
```

Effective SQL/BSON:

```
sex == 'female' AND (birthdate > '1995-01-01' AND surname != 'Doe')
ORDER BY birthdate DESC
LIMIT 5
```

### 12) Correlated sort (MongoDB)

> **Module required**: `tmf630-toolkit-mongo-aggregation`. JPA-only services skip this
> section; the plain `Sort` resolver continues to 400 on correlated terms. See
> [`docs/correlated-sort.md`](./docs/correlated-sort.md) for the full design note (URL
> grammar, semantics, capability matrices for both grammars, module layout).

TMF Open API resources frequently encode attributes as arrays of `{name, value}`
objects (Characteristics, ExternalReferences, RelatedParty, etc.). Sorting by, say, the
`value` of the `characteristic` whose `name` equals `'price'` is **not expressible in a
plain `find()` query** — sorting on `characteristic.value` picks the min/max value
across the whole array, not the value of a specific element. The `mongo-aggregation`
module addresses this with an `Aggregation`-based execution path triggered by two new
sort grammars.

#### Two grammars, one IR, one executor

Both grammars produce the same internal AST and run through the same aggregation
pipeline emitter. Pick whichever reads better at the call site.

| Grammar         | Example sort term                                        | Notes                                                                                                                    |
| --------------- | -------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------ |
| **JSONPath**    | `$.characteristic[?(@.name == 'price')].value`           | Rich predicates (`&&`, `\|\|`, `==`, `!=`, `>`, `<`, `>=`, `<=`); the same syntax used by `filter=`.                     |
| **Simple-rich** | `characteristic[name=price].value`                       | Equality only, terse, default-key inference (`arr[X]` → `arr[id=X]`); supports `min` / `max` / `str` / `num` / `date` functions. |

Plain dotted sort terms (`-createdOn,+id`) keep the existing cheap `find()` path —
there is no regression for non-correlated requests. The branch happens at the
controller and is one `if`.

#### Consumer pattern

**Recommended shape** — controllers declare `TmfRichPageable` as the single
sort+paging parameter. `TmfRichPageable` extends Spring Data `Pageable` and additionally
exposes `tmfSort()` carrying both plain and correlated terms:

```java
@RestController
class ProductController {

  private final ProductRepository repository;
  private final Tmf630MongoCorrelatedSortExecutor correlatedExecutor;

  ProductController(
      ProductRepository repository,
      Tmf630MongoCorrelatedSortExecutor correlatedExecutor) {
    this.repository = repository;
    this.correlatedExecutor = correlatedExecutor;
  }

  @GetMapping("/products")
  @Tmf630Response
  Page<Product> list(
      @QuerydslPredicate(root = Product.class) Predicate filter,
      TmfRichPageable pageable) {

    if (pageable.tmfSort().requiresAggregation()) {
      return correlatedExecutor.findAll(Product.class, filter, pageable.tmfSort(), pageable);
    }
    return repository.findAll(filter, pageable);
  }
}
```

`pageable.getSort()` returns the **plain subset** of the sort (or `Sort.unsorted()`
when every term is correlated). When the correlated-sort branch fires, the executor
reads sort via `pageable.tmfSort()`. The find()-path call simply passes `pageable` to
Spring Data — its `getSort()` handles plain terms correctly and returns unsorted when
correlated terms are present (the correlated-sort branch handles those itself, so the
find()-path case never sees correlated terms).

**Three-parameter shape** — also supported, identical end-state semantics. Useful if
you have an existing controller using Spring Data `Pageable` and want to add
correlated-sort awareness incrementally:

```java
@GetMapping("/products")
@Tmf630Response
Page<Product> list(
    @QuerydslPredicate(root = Product.class) Predicate filter,
    TmfSort sort,
    Pageable pageable) {

  if (sort.requiresAggregation()) {
    return correlatedExecutor.findAll(Product.class, filter, sort, pageable);
  }
  return repository.findAll(filter, pageable.withSort(sort.toPlainSort()));
}
```

`@Tmf630Response` works identically across both branches — the advice operates on the
returned `Page<T>` shape, not on how the page was built. The correlated-sort executor
returns a standard `PageImpl<T>`, so `Content-Range` / `X-Total-Count` /
`X-Result-Count` / `Link` headers and `200` / `206` / `416` status differentiation all
apply to correlated-sort responses with no extra wiring. `@Tmf630Response(depth = N)`
also works as documented in section 5.

`Tmf630MongoCorrelatedSortExecutor` is auto-wired from the aggregation module.
Plain-only controllers using `Sort` as the parameter type are unchanged — they continue
to 400 on correlated terms exactly as before.

#### Sample resource

The examples below assume a typical TMF Product Offering resource:

```json
[
  { "id": "1",
    "characteristic": [
      { "name": "price", "value": 20.5 },
      { "name": "color", "value": "blue" },
      { "name": "size",  "value": "large" }
    ]
  },
  { "id": "2",
    "characteristic": [
      { "name": "price", "value": 18 },
      { "name": "color", "value": "blue" },
      { "name": "size",  "value": "small" }
    ]
  },
  { "id": "3",
    "characteristic": [
      { "name": "stock", "value": "none" },
      { "name": "color", "value": "blue" },
      { "name": "size",  "value": "small" }
    ]
  }
]
```

#### Example A: sort by the value of a specific characteristic — JSONPath

Sort ascending by the `value` of the `price` characteristic:

```http
GET /api/products?sort=$.characteristic[?(@.name == 'price')].value
```

For the dataset above the result order is:

```
2 (price 18), 1 (price 20.5), 3 (no price → null sorts last regardless of direction)
```

To exclude documents that don't have a `price` characteristic, pair the sort with an
explicit filter:

```http
GET /api/products
  ?filter=$[?(@.characteristic[?(@.name == 'price')])]
  &sort=$.characteristic[?(@.name == 'price')].value
```

Result: `2, 1`.

#### Example A.1: filter and sort that both target an auto-promoted `id` field

A common TMF pattern is to filter `productOffering` documents whose `prodSpecCharValueUse`
array contains an entry with a specific `id`, and sort by a value taken from that same
entry. Realistic shape:

```json
{
  "id": "PO-1",
  "prodSpecCharValueUse": [
    { "id": "RC_OFFER_TYPE", "productSpecCharacteristicValue": [{ "value": "Bronze" }] },
    { "id": "RC_DURATION",   "productSpecCharacteristicValue": [{ "value": "12M" }] }
  ]
}
```

```http
GET /api/productOffering
  ?filter=prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')]
  &sort=prodSpecCharValueUse[id=RC_OFFER_TYPE].productSpecCharacteristicValue.value
  &limit=5
```

Returns documents whose array contains a `RC_OFFER_TYPE` entry, ordered by that entry's
nested `value`. Both the filter and the sort target the nested `id` field; Spring Data
Mongo auto-promotes nested `id` properties to BSON `_id` on write, and the toolkit
applies the same mapping on both code paths so the request shape works whether or not
a correlated sort is present.

#### Example B: same sort, simple-rich form

```http
GET /api/products?sort=characteristic[name=price].value
```

Identical end state to Example A. Both lower to the same `Aggregation` pipeline.

#### Example C: default-key shorthand

When `name` is the bracket key (or whatever you've configured via
`opentmf.tmf630.mongo-aggregation.simple-rich.default-key`), you can drop the `name=`
prefix:

```yaml
opentmf:
  tmf630:
    mongo-aggregation:
      simple-rich:
        default-key: name
```

```http
GET /api/products?sort=characteristic[price].value
```

Same result as Example B.

#### Example D: descending with paging

```http
GET /api/products?sort=-characteristic[name=price].value&offset=0&limit=10
```

Returns documents ordered by `price` descending. Documents without a `price`
characteristic sort **last** in descending (mirrors ascending-puts-null-first).

#### Example E: tie-breaking with a plain term

When multiple documents resolve to the same correlated key, MongoDB does not guarantee
a stable order between them. Append a stable plain term to make it deterministic:

```http
GET /api/products?sort=-characteristic[name=price].value,+id
```

#### Example E.1: multi-term sort with multiple correlated keys

A single sort string may carry **N correlated terms** plus optional plain terms. Each
term is comma-separated, takes the usual `+` / `-` direction prefix, and is honoured in
declaration order. The executor emits one synthetic key per correlated term
(`_sortKey0`, `_sortKey1`, …) inside `$addFields` and the final `$sort` stage orders by
all of them in the order the user wrote.

Two JSONPath terms — primary descending by `price` value, secondary ascending by
`stock` value:

```http
GET /api/products?sort=-$.characteristic[?(@.name == 'price')].value,+$.characteristic[?(@.name == 'stock')].value
```

The same two-correlated-key pattern in simple-rich:

```http
GET /api/products?sort=-characteristic[name=price].value,+characteristic[name=stock].value
```

Grammars can mix in a single sort — JSONPath + simple-rich + plain tiebreaker, in any
order:

```http
GET /api/products?sort=-$.characteristic[?(@.name == 'price')].value,+characteristic[name=stock].value,+id
```

The `+id` tail keeps the result deterministic when the two correlated keys also tie.
Plain terms in the mix don't force a different execution shape — the presence of any
correlated term is what routes the request through the aggregation pipeline; plain
terms then ride along inside the same `$sort` stage.

#### Example F: nested correlation (two levels deep)

For TMF `ServiceOrder`-shaped resources where the array hop chains through another
array, both grammars allow multi-level chaining.

JSONPath:

```http
GET /api/serviceOrder
  ?sort=$.serviceOrderItem[?(@.id == 'A100')]
         .service.serviceCharacteristic[?(@.name == 'kafkaEventId')]
         .value
```

Simple-rich:

```http
GET /api/serviceOrder
  ?sort=serviceOrderItem[id=A100].service.serviceCharacteristic[name=kafkaEventId].value
```

The translator emits one `$let` per array level, defensively wrapping each `input` in
`$ifNull: [..., []]` so a missing intermediate array resolves cleanly to `null` at the
leaf instead of erroring at runtime.

#### Example F.1: trailing dotted path crossing an object intermediate

When the trailing path (after the last `[...]`) crosses an object intermediate before
reaching a nested array, simple-rich treats the whole trailing portion as a Mongo path
expression rather than a chain of naked hops. This works because Mongo auto-traverses
objects and auto-projects fields across arrays.

```http
GET /api/serviceOrder?sort=serviceOrderItem[A100].service.serviceCharacteristic.value
```

Lowering: one explicit hop on `serviceOrderItem` with predicate `id == 'A100'`
(default-key shorthand), and the trailing `service.serviceCharacteristic.value` becomes
the leaf path. The translator emits:

```js
$let: {
  vars: {
    m0: { $first: { $filter: {
      input: { $ifNull: [ "$serviceOrderItem", [] ] },
      as: "c",
      cond: { $eq: [ "$$c.id", "A100" ] }
    }}}
  },
  in: { $min: "$$m0.service.serviceCharacteristic.value" }
}
```

Mongo evaluates `$$m0.service.serviceCharacteristic.value` by traversing through the
`service` sub-document and projecting `.value` across `serviceCharacteristic`'s
elements. For single-element arrays (the common TMF case where each
`prodSpecCharValueUse` has one `productSpecCharacteristicValue`), the result is
effectively that element's `value`. For multi-element arrays, the executor folds the
auto-projected array with `$min` (ASC) or `$max` (DESC) so each synthetic sort key
stays scalar AND the ordering matches MongoDB's pre-2.1.2 native array-key sort
semantics — write `.min(value)` / `.max(value)` explicitly when you want the aggregator
at the leaf rather than the implicit direction-aware reduction.

> History: 2.1.2 fixed a "parallel arrays" crash by wrapping such leaves in
> `$arrayElemAt: [path, 0]`, which silently switched ordering to "first matching element
> regardless of direction". 2.1.3 restored the direction-aware reduction (`$min` ASC /
> `$max` DESC) so the pre-2.1.2 behaviour is back without re-introducing the crash. See
> CHANGELOG [2.1.3] *"Restored MongoDB's native array-key sort semantics"*.

**JSONPath equivalents.** Plain trailing dotted paths
(`serviceOrderItem[?(@.id=='A100')].service.serviceCharacteristic.value`) work in
JSONPath too — the path traversal is identical. The **simple-rich only** limitation
applied to multiple inner-array hops without predicates; JSONPath requires a `[?(...)]`
predicate at every explicit array hop. For a coercion-only function leaf (e.g.
`.service.serviceCharacteristic.num(value)`) both grammars now produce the same
translation since 2.1.3 — pre-function dotted segments stay inside the FieldRef path
rather than being promoted to naked hops, so object intermediates like `service` are
no longer a footgun.

#### Example G: aggregator functions (simple-rich AND JSONPath)

For arrays where multiple elements match the bracket predicate (or where you don't want
predicate-based selection at all), both grammars expose `min` and `max` aggregator
functions:

```http
GET /api/products?sort=-characteristic[name=score].max(value)
GET /api/products?sort=-$.characteristic[?(@.name == 'score')].max(value)
```

For each document, take the **maximum** `value` across all characteristics whose `name`
is `score`, and order documents by that.

```http
GET /api/products?sort=+characteristic[name=score].min(value)
GET /api/products?sort=+$.characteristic[?(@.name == 'score')].min(value)
```

Same shape, ascending by minimum. JSONPath gained this in 2.1.3.

#### Example H: type coercion (simple-rich AND JSONPath)

When the leaf field is `Object`-typed across documents (a number in some, a string in
others), MongoDB's BSON sort order groups by **type first** then value — strings
cluster after numbers regardless of intuitive ordering. Coerce to a uniform type:

```http
GET /api/products?sort=characteristic[name=value].str(value)
GET /api/products?sort=$.characteristic[?(@.name == 'value')].str(value)
```

All values are coerced to string before sorting. Failures degrade to `null` (sort order
applies to the null per the asc-first / desc-last rule). Available coercions: `str`
(string), `num` (double), `date` (BSON Date — accepts ISO-8601, numeric ms-since-epoch,
ObjectId).

Per TMF-630 §4.7, the coercion wrapper may also enclose the entire sort term. All four
forms below produce the same aggregation pipeline:

```http
# Simple-rich, inner-wrapper form
GET /api/products?sort=characteristic[name=value].num(value)

# Simple-rich, outer-wrapper form (equivalent)
GET /api/products?sort=num(characteristic[name=value].value)

# JSONPath, inner-wrapper form (added in 2.1.3)
GET /api/products?sort=$.characteristic[?(@.name == 'value')].num(value)

# JSONPath, outer-wrapper form (added in 2.1.3)
GET /api/products?sort=num($.characteristic[?(@.name == 'value')].value)
```

Outer wrappers compose recursively, so `num(str(arr[X].leaf))` and
`num(str($.arr[?(@.id=='X')].leaf))` are both accepted.

**Multi-value array semantics** (2.1.3). When the leaf path crosses an inner array
intermediate AFTER the predicate-filtered hop — e.g.
`prodSpecCharValueUse[id=X].productSpecCharacteristicValue.num(value)` where
`productSpecCharacteristicValue` is a list — the coercion runs **per element**, then
the converted values are reduced direction-aware (ASC: `$min`; DESC: `$max`). So
`["105.34", "12.2", "4.31"]` under ASC gives `4.31`, not the lex-min `"105.34"`
converted. This matches the documented "coerce each value … numeric order" semantics.
Single-element inner arrays are unaffected. Before 2.1.3 the coercion ran on the
lex-extreme element, giving subtle wrong-order results for string-stored numerics
(DNext convention).

#### Example I: composing aggregator and coercion

Both orderings parse and run, but produce different results on mixed-type input:

```http
# Recommended: coerce each element first, then aggregate
GET /api/products?sort=characteristic[name=value].max(str(value))

# Possible but rarely intended: BSON-aggregate first, then coerce result
GET /api/products?sort=characteristic[name=value].str(max(value))
```

For mixed-type fields, prefer the inner-coercion form — `max(str(...))`. The outer
form's BSON ordering ranks strings above numbers regardless of intuitive ordering and
is rarely what users mean.

#### Example J: TMF-630 shorthand and `[*]` wildcard for sort

Per TMF-630, `$.` may be omitted from a JSONPath sort term. Canonical JSONPath users
can also include `[*]` as the explicit projection sigil. All four of the following
parse to the same `SortPath` and produce the same Mongo aggregation pipeline:

```http
GET /api/products?sort=$.characteristic[?(@.name == 'price')].value
GET /api/products?sort=characteristic[?(@.name == 'price')].value
GET /api/products?sort=$.characteristic[?(@.name == 'price')][*].value
GET /api/products?sort=characteristic[?(@.name == 'price')][*].value
```

The classifier identifies any sort term containing `[?(...)]` or `[*]` as JSONPath even
when `$.` is absent, and the parser strips `[*]` outside quoted strings before lowering
to the IR. This keeps URLs interoperable with external JSONPath tooling (jsonpath.com,
Jayway evaluation) without the toolkit having to choose between strict-prefix-required
and tolerant.

**Quote styles.** Both `'...'` and `"..."` are accepted as string-literal delimiters in
sort predicates, matching the filter parser and canonical Jayway evaluation. The two
forms produce identical AST:

```http
GET /api/products?sort=$.characteristic[?(@.name == 'price')].value
GET /api/products?sort=$.characteristic[?(@.name == "price")].value
```

Added in 2.1.3 — earlier the sort parser only accepted `'`, making the toolkit
internally inconsistent with the filter parser.

#### Example K: positional-index sort `[N]` (JSONPath only)

TMF-630 Part 6 defines JSONPath index access (`[n]`, 0-based) and allows any JSON Path
expression as a Sort-Field. The JSONPath sort grammar accepts `[N]` as a hop, selecting
the **literal Nth element** — never the min/max direction fold used for `[*]` / plain
array paths:

```http
# Sort by the first element's value
GET /api/products?sort=$.characteristic[0].value

# Predicate narrows the outer element, [1] picks the literal second inner element
GET /api/orders?sort=$.serviceOrderItem[?(@.id == 'X')].service.serviceCharacteristic[1].value

# Composes with coercion — converts the picked element only
GET /api/products?sort=$.characteristic[0].num(value)
```

An out-of-bounds index yields a `null` sort key, which lands last regardless of
direction per the standard missing-key contract.

**Positional requires the JSONPath form** (`$.arr[0].value`). The bare simple-rich
spelling `arr[0].value` keeps its default-key meaning (`arr[id=0].value`) for backward
compatibility with numeric-id consumers.

#### Capability cheat-sheet — what each grammar accepts

| Construct                                                                                | Plain              | Simple-rich                                                                              | JSONPath                                                             |
| ---------------------------------------------------------------------------------------- | ------------------ | ---------------------------------------------------------------------------------------- | -------------------------------------------------------------------- |
| Equality match                                                                           | (n/a — single field) | yes                                                                                    | yes                                                                  |
| Comparison operators (`>`, `<`, `>=`, `<=`, `!=`)                                        | n/a                | drop to JSONPath                                                                         | yes                                                                  |
| Logical `&&` / `\|\|` in predicate                                                       | n/a                | drop to JSONPath                                                                         | yes                                                                  |
| Multi-level chained correlation                                                          | n/a                | yes                                                                                      | yes                                                                  |
| Predicate on a sub-array of the matched element                                          | n/a                | drop to JSONPath                                                                         | yes                                                                  |
| Aggregator functions (`min`, `max`)                                                      | n/a                | yes                                                                                      | yes (added in 2.1.3 — leaf-call and outer-wrap forms)                |
| Coercion wrappers (`str`, `num`, `date`)                                                 | n/a                | yes                                                                                      | yes (added in 2.1.3 — leaf-call and outer-wrap forms)                |
| Default-key bracket shorthand `arr[X]`                                                   | n/a                | yes                                                                                      | n/a                                                                  |
| Trailing dotted path crossing object/array intermediates (e.g. `arr[X].deep.path.value`) | n/a                | yes — Mongo path auto-traversal (min/max element of multi-element arrays per `$sort` direction) | rejected (400 — JSONPath requires a predicate at every array hop)  |
| JSONPath wildcard `[*]` (transparent projection)                                         | n/a                | n/a                                                                                      | accepted — stripped at parse time                                    |
| Positional index `[N]` (literal Nth element, 0-based)                                    | n/a                | n/a — `arr[0]` means `arr[id=0]` (default-key shorthand)                                 | yes (added in 2.1.4 — `$arrayElemAt`, out-of-bounds → nulls-last)    |
| Recursive descent (`..`), array slices (`[0:5]`), JSONPath functions (`length()`)        | rejected           | n/a                                                                                      | rejected (HTTP 400)                                                  |
| Trailing predicate without leaf field                                                    | n/a                | n/a                                                                                      | rejected (HTTP 400)                                                  |
| Mixed with plain terms in one comma-separated sort                                       | yes                | yes                                                                                      | yes                                                                  |

#### Runtime requirements

- **MongoDB 4.0 or newer.** The aggregation path uses `$convert ... onError`,
  introduced in 4.0. The cheap `find()` path (plain sorts only) has no version
  requirement beyond what the base toolkit already supports.
- The new module's auto-configuration registers `Tmf630MongoCorrelatedSortExecutor`
  only when a `MongoTemplate` bean is on the classpath; without one, the bean is not
  created and no behaviour changes for non-Mongo services that happen to pull the
  dependency transitively.

### 13) PostgreSQL with JSONB as a document DB

> **Module required**: `tmf630-toolkit-jsonb`. Enables mode 4 from the
> [Backend modes](#backend-modes-supported) list. This section covers the base backend
> (no master-detail split); §15 covers the split variant.

Postgres is a compelling document DB when your service also needs SQL-native features
(triggers, materialised views, native regex, transactional multi-row writes) that a
plain Mongo backend can't offer. The `tmf630-toolkit-jsonb` module lets you store the
whole domain payload in a `jsonb` column and still serve TMF-630 filter/sort/paging
against it via Postgres SQL/JSON path — no ORM object graph, no lazy-load surface, no
`@OneToMany` joins.

#### Setup

1. Add the module to your service's `pom.xml`:
   ```xml
   <dependency>
     <groupId>org.opentmf.query</groupId>
     <artifactId>tmf630-toolkit-jsonb</artifactId>
   </dependency>
   ```
2. Model your storage as a JPA row entity annotated `@Tmf630JsonbBacked`, holding the
   domain payload in a `jsonb` column:
   ```java
   @Entity
   @Table(name = "product_order_row")
   @Tmf630JsonbBacked(domainType = ProductOrder.class)
   public class ProductOrderRow {
     @Id String id;
     @JdbcTypeCode(SqlTypes.JSON) ProductOrder payload;   // typed POJO — see mapping choices below
     // ...
   }
   ```
3. Bootstrap discovers `@Tmf630JsonbBacked` via the JPA metamodel. Reads and writes go
   through auto-configured beans; you don't wire anything else.

**The table name is written into the module's SQL as it is** (`@Table(name)`, else the class
name in snake case). The module reads `name` only; `@Table(schema = …)` is ignored, so the
connection's `search_path` decides the schema, or the name carries it (`dnms.product_order_row`).
Since 3.6.0 startup checks that the name is ONE table reference. Every form PostgreSQL accepts
passes:
- a quoted mixed-case name, `@Table(name = "\"ProductOrderRow\"")`, also with a space or a dot
  inside the quotes;
- `$` or non-ASCII letters in an unquoted name;
- two or three dot-separated parts, each quoted or not;
- whitespace at the two ends of the name, which is written into the SQL unchanged.

The check does not ask the database. A name it passes can still fail at the first query, as in
3.5.2: backticks (`` `message` ``, Hibernate's quoting, which PostgreSQL does not read) and four or
more dot-separated parts.

Startup refuses, outside double quotes:
- whitespace inside the name;
- `;`, `,` (a join), `?` (the JDBC driver reads it as a parameter);
- a comment marker (`--`, `/*`);
- a parenthesis.

It also refuses text directly before an opening or after a closing double quote other than `.`
(`m"x"`, `"message"m`: a table with an alias, whose `INSERT` is a syntax error),
and a double quote that is never closed. Such a name only worked by accident: `message m` is read
by a `SELECT` as a table with an alias, and refused by an `INSERT`.

> **Jackson 3 required (since 3.1.0).** The module's executors (de)serialize payloads
> through a **`tools.jackson.databind.ObjectMapper`** bean — Jackson 3, not the legacy
> `com.fasterxml.jackson.databind` line. Spring Boot 4 auto-configures a `JsonMapper`
> (an `ObjectMapper` subtype) out of the box, so most services need nothing extra.
> On Spring Boot 3, add `tools.jackson.core:jackson-databind` and declare a
> `JsonMapper` bean yourself; without one the boot fails fast with a
> `Tmf630JsonbConfigurationException` naming the missing bean. The shared annotations
> namespace (`com.fasterxml.jackson.annotation` — `@JsonInclude`, `@JsonIgnore`, …)
> is unchanged and works with both lines.

#### Payload column mapping — pick your ergonomic

The Java type on the `payload` field is entirely the caller's choice — the toolkit's
filter/sort executors query via native SQL against `payload->>'field'` /
`jsonb_path_query(payload, ...)` and never touch the Java field via JPA. So all three
common mappings below interoperate with `@Tmf630JsonbBacked` unchanged; pick by what's
easiest to work with in your domain code.

| Shape | Field declaration | Best for |
|---|---|---|
| **Typed POJO** *(recommended default)* | `@JdbcTypeCode(SqlTypes.JSON) ProductOrder payload;` | Stable, Jackson-mappable domain. Zero-boilerplate access (`row.getPayload().getPrice()`). Hibernate does the (de)serialization at the boundary. |
| **`JsonNode`** | `@JdbcTypeCode(SqlTypes.JSON) JsonNode payload;` | Polymorphic payloads whose runtime shape isn't fixed; partial-read hot paths where you only need one field 90% of the time; audit / pass-through paths that log or reshape raw JSON. Typed access via `mapper.treeToValue(node, ProductOrder.class)` when needed. |
| **`String`** | `@JdbcTypeCode(SqlTypes.JSON) String payload;` | Escape hatch — proxy/webhook flows where the payload passes through as-is, or migrating legacy code that already handles String↔JSON manually. Every touch of the field is a `JacksonUtil` call; weakest type signal. |

Trade-offs to weigh:
- **Type safety** — Typed POJO wins; `JsonNode` and `String` push checks to runtime.
- **Read cost** — Typed POJO deserializes the whole payload on every read even when
  only one field is needed. `JsonNode` defers to on-demand traversal. `String` defers
  to the caller.
- **Schema drift tolerance** — `JsonNode` and `String` tolerate unknown/new fields
  transparently; Typed POJO's tolerance depends on your Jackson configuration
  (`FAIL_ON_UNKNOWN_PROPERTIES`).
- **Query side is unaffected** either way — `filter=` / `sort=` / `fields=` behave
  identically across all three because the toolkit reads via SQL, not JPA.

The examples further down use the typed-POJO shape for readability, but everything
applies to `JsonNode` / `String` mappings unchanged.

#### Level 1 (easiest) — transparent URL binding via `@Tmf630JsonbFilter` (since 3.1.0)

The JSONB counterpart of `@QuerydslPredicate`: one annotation binds the **full** TMF-630
attribute-filter grammar — dot-suffix operators, §4.4 encoded operator literals,
comma/semicolon OR lists with escapes, allowlists, clause/value limits, `filter=`
JsonPath (split-collection aware), and `filter.combineWithAttributes` — into a ready
`JsonbClause`:

```java
@GetMapping
@Tmf630Response
Page<ProductOrder> search(
    @Tmf630JsonbFilter(root = ProductOrder.class) JsonbClause clause,
    TmfSort sort,
    Pageable pageable) {
  return executor.findAll(ProductOrder.class, clause, sort, pageable, this::fieldType);
}
```

`root` is the **domain** (payload POJO) type — field paths and value coercion resolve
against it, with unknown fields honoring `on-unknown-field` and nested paths gated by
`allow-nested-paths-docdb`. The binding registers automatically when Spring MVC and the
`Tmf630FilterSettings` bean are present (the attribute-filtering starter provides the
bean out of the box). For the URLs of the `Tmf630JsonbUrlBindingParityIT` battery, the same URL
returns the same result set as a QueryDSL-terminal endpoint. Where JSONB answers differently:

- `.regex` runs natively here (Postgres `~`/`~*`), while the JPA column backend renders only the
  LIKE-expressible subset and answers `400` outside it (JPA gap analysis §3.6, resolved in 3.4.0);
- an operator the QueryDSL terminal refuses for the field's declared type (a string operator such
  as `contains` on a number, an ordering on an `Object` field, `=~` on a non-string, a literal its
  type cannot read) answers on JSONB by the stored text;
- `filter=` accepts PostgreSQL's own jsonpath (see "What `filter=` does NOT support");
- `ne` / `nin` / `!=` (see "What `ne`, `nin` and `!=` mean on each backend");
- an unknown field inside `filter=` matches nothing on JSONB, where the QueryDSL terminal drops
  it under `IGNORE`;
- `regex.max-length` applies on JSONB only under the opt-in below;
- a value stored in another JSON type than the field declares is read by its text or the field's
  cast (lenient), where Mongo compares type-exactly (see the next section).

#### A value of another JSON type: lenient on JSONB, by intention

The JSONB backend reads a stored value of another JSON type than the field declares, by its text
or the field's cast. This is intended. A general-purpose library does not drop a row because a
producer wrote `"2.5"` where the model says a number.

Measured on PostgreSQL 18.1 with the default settings, the same as in 3.5.2:
- `d.eq=2.5` on a `BigDecimal` field finds the number `2.50` and the string `"2.5"`;
- `l.in=1,5` on a `Long` field finds `1`, `5` and the string `"5"`;
- `d.gt=2` finds `2.50`, `9.25` and the string `"2.5"`;
- on an `Object` field the value is compared as text, so an ordering follows text order: `o.gt=10`
  finds `7`.

The exceptions:
- **Type-exact equality is the opt-in `equality=containment`.** It covers `EQ` and `IN` only, and
  the GIN index serves it: `d.eq=2.5` then finds only `2.50`. Ranges stay lenient.
- **`filter=` compares as SQL/JSON path does.** `$[?(@.l == 5)]` does not find `"5"`, as in 3.5.2.
- **One unreadable value fails the field under the default `cast-mode=strict`.** An `Integer`
  field that holds `5.0` makes every typed filter and sort on that field, outside arrays, answer a
  500 (`invalid input syntax for type bigint: "5.0"`), as in 3.5.2. `cast-mode=lenient` avoids the
  500: `5.0` is then no match, because `bigint` does not read it, and `"5"` still matches `5`.

**Mongo is type-exact, as released.** The same requests on Mongo:
- `d.eq=2.5` finds only `2.50`;
- `l.in=1,5` finds only `1` and `5`;
- `d.gt=2` finds only `2.50` and `9.25`.

Numbers compare by value (`i.eq=5` finds `5` and `5.0`), never with strings. A lenient Mongo would
be an opt-in, built when a project asks for it.

#### A field of an open JSON type: `Map`, `JsonNode` (since 3.6.0)

A TMF characteristic's `value` can hold any JSON value, so a service declares it as a `Map` or a
Jackson `JsonNode`. A URL filter on such a field reads its value as JSON, the same way on JSONB and
on Mongo. Before 3.6.0 every such request answered 400.

| Request | Finds |
| --- | --- |
| `characteristic.value=42` | the number 42 (also stored as `42.0`) and the string `"42"` |
| `characteristic.value=true` | the boolean and the string `"true"` |
| `characteristic.value=alpha` | the string `"alpha"` |
| `characteristic.value.gt=10` | stored numbers above 10 only; `gt=alpha` answers 400 (`Operator requires a number for the JSON-typed field: characteristic.value`) |
| `characteristic.value.contains=lph` (and the other string operators) | stored strings only |

- `ne`, `nei` and `nin` keep each backend's own reading (see "What `ne`, `nin` and `!=` mean on
  each backend").
- JPA answers 400: a value cannot be compared with a JSON column.
- An `Object` field keeps its own released behaviour.
- A path below the field (`characteristic.value.amount`) is an unknown field.

**`filter=` compares as JSONPath does, the URL form as JSON.** On a JSONB-backed entity:
- `characteristic.value=42` finds a stored `"42"`;
- `filter=$[?(@.characteristic[?(@.value == 42)])]` does not find it: SQL/JSON path compares within
  one JSON type, so `== 42` finds numbers and `== '42'` finds strings.

Use the URL form when a producer may have written either.

On PostgreSQL:
- equality and `in` are sent as `payload @? ?::jsonpath`, which `GIN (payload jsonb_path_ops)`
  serves;
- the other operators are sent as `jsonb_path_exists(payload, ?::jsonpath)`.

#### A payload field in a real column: `@Tmf630JsonbColumn` (since 3.6.0)

A JSONB filter or sort on a date reads the whole table:
- PostgreSQL refuses an index on the toolkit's date and time casts (see "Indexes for a
  JSONB-backed entity");
- a table partitioned on a date is never pruned by a JSON expression.

Declare the field as a real column of the row entity instead, as a copy of the payload's value. The
payload stays the complete document, and the response is still read from it.

```java
@Entity
@Tmf630JsonbBacked(domainType = CommunicationMessage.class)
public class CommunicationMessageRow {
  @Id private String id;
  @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb") private String payload;

  @Tmf630JsonbColumn(path = "sendTime")            // the domain field it copies
  @Column(name = "sent_at") private OffsetDateTime sentAt;

  @Tmf630JsonbColumn(path = "owner") private String owner;
}
```

- **What uses the column:** every URL value operator on the path (`sent_at >= ?`, `owner IN (?, ?)`)
  with a typed bind, the sort (`ORDER BY sent_at`), and the count. An ordinary index serves them,
  and a table partitioned on the column is pruned.
- **What still reads the payload:**
  - a `filter=` JSONPath;
  - the response;
  - the null tests under the default `isnull-semantics: MISSING_ONLY`: a NULL column cannot tell an
    absent key from a JSON null, so an `isnull` on the partition field does not prune;
  - on a column that is not text, the string operators (`contains`, `like`, `eqi`, `regex`, …).
- **The answers stay the released ones.** A field absent from the payload is a NULL column, and `ne`,
  `in` and the orderings answer on it as on the payload. One difference, by construction: a value no
  cast reads cannot be stored in the column at all. Where the payload's strict cast failed with a
  500, the column answers.
- **What may be declared:** a scalar at a fixed path, with the domain field's Java type (an enum may
  be copied into a `String`). Startup refuses:
  - a path through a list;
  - a primitive field (`int`), which cannot hold the NULL that an absent field must be (use
    `Integer`);
  - a column name that is not a plain SQL identifier (letters, digits and `_`): it is written into
    the SQL, so a quoted or spaced name is refused by name. The entity's table name follows the
    rule every JSONB entity follows (see above): any table reference PostgreSQL accepts.
- **Nothing changes for an entity that declares nothing.**

Measured on PostgreSQL 18.1, 1,000,000 rows (design note `docs/JSONB_DECLARED_COLUMN.md`):

| Request | Today (JSON expression) | Declared column |
| --- | --- | --- |
| a page of one month's messages, newest first | 27,847 buffers, 759 ms | 24 buffers, 0.2 ms |
| the newest 20, sorted by the date | 2,862 ms | 0.3 ms |
| equality on `owner` (1 in 1,000) | 27,771 buffers | 5 buffers |
| one month's page, table partitioned monthly on the column | all 12 partitions | 1 partition, 22 buffers |

**Keeping the column and the payload equal is the service's duty on every write.**
- A JPA save fills the declared fields from the domain object first:

  ```java
  row.setPayload(mapper.writeValueAsString(message));
  Tmf630JsonbColumns.copy(message, row, mapper);
  repository.save(row);
  ```

  `copy` reads the domain object through its public accessors (a record's components, or JavaBeans
  getters) and sets each declared field through the row's public setter; a declared field without
  one is refused when `copy` is called.

- A hand-written update sets the payload and the column in ONE statement. This is the only way that
  also moves a row to its new partition:

  ```sql
  UPDATE communication_message
     SET payload = jsonb_set(payload, '{sendTime}', to_jsonb(?::text)), sent_at = ?::timestamptz
   WHERE id = ?
  ```

- PostgreSQL offers no way around this. A trigger cannot fill or change a partition key, and a
  generated column refuses a date cast and cannot be a partition key.
- In the service's tests, `Tmf630JsonbColumnCheck.mismatches(CommunicationMessageRow.class)` (a
  bean) lists the ids of the rows where a column and the payload differ.
  - It casts the payload's text to the column's own SQL type, read from the database catalog, and
    compares with `IS DISTINCT FROM`. So it is exact for the declared type, and NULL equals an
    absent key.
  - It reads the whole table, so it belongs in a test or a maintenance job, not in a request.

#### Behaviour switches (since 3.6.0)

Every default is the 3.5.2 behaviour; each switch is an opt-in.

| Property | Default | Opt-in | What the opt-in changes |
| --- | --- | --- | --- |
| `opentmf.tmf630.jsonb.equality` | `extraction`: `payload->>'f' = ?`, cast by the field's type; an expression index on that exact expression serves it; a value stored in another JSON type is found through its text (`?s=42` finds the number 42 in a String field) | `containment` | `EQ` / `IN` are `payload @> ?::jsonb`, served by `GIN (payload jsonb_path_ops)` and type-exact as on Mongo (`?s=42` no longer finds the number 42); an expression index made for equality no longer serves it |
| `opentmf.tmf630.jsonb.cast-mode` | `strict`: one stored value the field's cast cannot read (`"someday"` in a date, `"abc"` in a number) fails every typed filter and sort on that field at the top level and in nested objects, as the design's §6 recommends; inside an array an unreadable element is skipped (see below) | `lenient` | every typed cast reads only text PostgreSQL's input function accepts, so such a value is no match and sorts as a null; needs PostgreSQL 16 (the module refuses to start lenient below 16); no expression index serves a lenient typed range |
| `opentmf.tmf630.jsonb.apply-regex-max-length` | `false`: no length cap on a regex pattern, as before 3.6.0 | `true` | `.regex` / `.regexi` and `=~` longer than `opentmf.tmf630.attribute-filtering.regex.max-length` are the core's 400, as on JPA and Mongo; turn it on when callers send regex, because the pattern runs on the database |
| `opentmf.tmf630.jsonb.querydsl-acceptance` | `false`: JSONB does not ask the field's declared type, as in 3.5.2; `?quantity.contains=5` on an `Integer` answers rows, where JPA and Mongo answer 400 | `true` | every request the QueryDSL terminal refuses is the core's 400 with the core's message, before any SQL: a string operator (`eqi`, `contains`, `like`, …) or regex on a number, date, boolean or enum; `=~` on a non-string in `filter=`; a `filter=` literal the declared type cannot read (`@.quantity == 'abc'`); the regex cap; an ordered comparison with `null`; PostgreSQL-only jsonpath (`exists(…)`, item methods, `like_regex`, `starts with`, arithmetic, `$` references). The core's regex length cap, `opentmf.tmf630.attribute-filtering.regex.max-length`, applies under it even when `apply-regex-max-length` is `false`. A field of an open JSON type (`Object`, `Map`, `JsonNode`) counts as any type and is never refused for its type, so a search on a TMF characteristic's `value` keeps working. Unchanged under it: a negated group `!(…)` passes (its comparisons are checked), and an unknown field inside `filter=` narrows to no rows |

**Inside an array an unreadable element is skipped; at the top level strict fails as before;
`cast-mode=lenient` skips everywhere.** Inside an array (or a split collection) the default reads
a value only in its type's JSON or ISO-8601 form (`5`, `-1.5e3`, `true`, `2025-01-01`,
`08:00:00`, `2025-01-01T08:00:00Z`), so forms the cast would also read are skipped there:
`20250101`, `yes`, `t`, `1` as a boolean, `+7`, `.5`, `NaN`, `24:00:00`, `2025-1-1`, a lower-case
`z`. This needs nothing beyond PostgreSQL 15.

The module needs PostgreSQL 15 or later; 16 or later with `cast-mode=lenient`.

#### Indexes for a JSONB-backed entity

The toolkit creates no index; the service declares its indexes in its own migrations. Two kinds
serve the toolkit's queries, each only through the exact form the toolkit sends.

**A GIN index on the payload** serves `filter=`, and the URL equalities under
`equality=containment`:

```sql
CREATE INDEX product_order_payload_gin ON product_order USING gin (payload jsonb_path_ops);
```

- **A `filter=` with an equality in every `||` branch** is sent as `payload @? ?::jsonpath`, and
  the index serves it. Inside `&&`, one equality is enough. Examples:
  - `@.state == 'x'`;
  - `@.state == 'x' || @.state == 'y'`;
  - `@.state == 'x' && @.priority > 5`;
  - an array correlation on an equality, `@.characteristic[?(@.name == 'k3' && @.value == 'v')]`.
- **Every other `filter=` is sent as the function `jsonb_path_exists(payload, ?::jsonpath)`.**
  The index never serves the function, so such a filter scans the table, as every `filter=` did
  before 3.6.0. This covers a filter with no equality (ranges, `!=`, `=~`, null tests) and a `||`
  with a branch without one.
  - **Why it matters.** PostgreSQL plans a server-prepared statement generically after its first
    five executions, and that plan cannot see the path. In the operator form it would always pick
    the index, read all of it and recheck every row.
  - **"Surely keyed" is deliberately narrow.** The toolkit sends the operator only for an equality
    between a path made of plain keys, `[*]` and filters, and a string, number, boolean or null
    literal, combined by the `&&` / `||` rule above, or inside `exists(…)`.
  - **Called keyless on purpose**, although PostgreSQL might find a key: a positional subscript
    (`@.items[3].state == 'x'`), an item method (`@.state.type() == 'string'`), a negation
    (`!(@.state == 'x')`), a path compared with a path, and any shape the reader does not know.
    Each costs a scan, as in 3.5.2; none can read the whole index.
- **Under `equality=containment`, URL `EQ` and `IN`** on an object path or through an array are
  sent as `payload @> ?::jsonb`, and the index serves them.
- **Never served by the GIN index:** URL equality under the default `equality=extraction`, every
  other URL operator, and sorts. For those, use an expression index (below).

**An expression index per hot field** serves the URL operators under the defaults, and sorts. It
must be on exactly the expression the toolkit sends, cast included:

```sql
-- a String field: a one-segment path is payload->>'f', a longer one payload#>>'{a,b,c}'
CREATE INDEX product_order_city ON product_order ((payload#>>'{receiver,postalAddress,city}'));
-- an Integer or Long field: the bigint cast (BigDecimal and Double: ::numeric; Boolean: ::boolean)
CREATE INDEX product_order_priority ON product_order (((payload->>'priority')::bigint));
```

What such an index serves (measured on PostgreSQL 18.1, 200,000 rows, under PostgreSQL's default
plan cache):

- **Served:** equality and `in`; a sort on the field, ascending or descending; a range (`gt`,
  `lt`, …) on a typed field.
  - A COUNT of a range uses the index in every plan.
  - A paged range uses it when PostgreSQL plans for the value. After five executions of a
    server-prepared statement, its generic plan may prefer to read the table until the page is
    full.
- **Served by a variant of the index:**
  - `startswith`, `like` with a fixed prefix and a `regex` anchored on a fixed prefix
    (`^City42`) need the index created with `text_pattern_ops`:
    `((payload#>>'{receiver,postalAddress,city}') text_pattern_ops)`. That index also serves
    equality.
  - `eqi` needs an index on `LOWER(<the expression>)`.
- **Never served:** `ne`, `nin`, `contains`, `endswith`, the null tests, and a regex without a
  fixed prefix.
- **A date or time field cannot have such an index.** PostgreSQL refuses an index on the toolkit's
  `::date`, `::time`, `::timestamp` and `::timestamptz` casts of text ("functions in index
  expression must be marked IMMUTABLE"), so a range or a sort on a date field scans the table.
  Equality on a date field scans too: it keeps the extraction even under `equality=containment`.
- Under `cast-mode=lenient` no expression index serves a typed range (the guarded cast is not
  immutable either).

**What the indexes cost.** Measured on PostgreSQL 18.1 with 200,000 small documents (a table of
87 MB): the `GIN (payload jsonb_path_ops)` index is 17 MB, and one expression index on a short
field is about 1.4 MB. Every index is maintained on every write of the payload.

**Check a deployment.** Run `EXPLAIN (ANALYZE, BUFFERS)` on the SQL a real request sends, with its
parameters. The database's statement log shows both (`log_statement = 'all'`), and the
`auto_explain` module logs the plans production gets.
- A `filter=` with an equality must show a `Bitmap Index Scan` on the GIN index.
- A URL filter or a sort on an indexed field must show an `Index Scan` or a `Bitmap Index Scan` on
  that field's index.
- To see what a server-prepared statement gets after its fifth execution, run it six times in one
  session with `PREPARE` / `EXECUTE` before the `EXPLAIN EXECUTE`.

#### Level 2 — list endpoint via the read executor (programmatic control)

```java
@RestController
@RequestMapping("/productOrder")
class ProductOrderController {

  private final Tmf630JsonbFilterExecutor executor;
  private final JsonbSplitAwareFilterTranslator splitAwareTranslator;

  ProductOrderController(
      Tmf630JsonbFilterExecutor executor,
      JsonbSplitAwareFilterTranslator splitAwareTranslator) {
    this.executor = executor;
    this.splitAwareTranslator = splitAwareTranslator;
  }

  @GetMapping
  @Tmf630Response
  Page<ProductOrder> list(
      @RequestParam(required = false) String filter,
      TmfSort sort,
      Pageable pageable) {
    JsonbClause where = splitAwareTranslator.translate(ProductOrder.class, filter);
    return executor.findAll(ProductOrder.class, where, sort, pageable, this::fieldType);
  }

  private Class<?> fieldType(String fieldName) {
    // Optional type hints for typed casts; defaults to String if this returns null.
    return switch (fieldName) {
      case "totalPrice.value" -> Double.class;
      case "orderDate" -> Instant.class;
      default -> null;
    };
  }
}
```

That's the full read path. `filter=`, `sort=`, `fields=`, paging, headers, status codes,
and the TMF error body all apply automatically. The executor internally runs one
Postgres query that assembles the paged result and total count.

#### Level 3 — writes via a Spring Data JPA repository

Writes are ordinary JPA against the row entity. Serialise your domain POJO to JSON and
persist through `JpaRepository.save(...)`. The toolkit does not own the write path for
the base (non-split) case — Postgres is your database and Spring Data JPA is the write
API.

#### Level 4 (advanced) — regex, correlated sort, native SQL/JSON path

The JSONB backend supports the full JsonPath grammar for `filter=` and `sort=` — array
correlation (`@.characteristic[?(@.name == 'price')]`), positional index (`@.items[3].state`),
`length()`, regex (`=~ /pattern/i` when `regex.enabled=true`), and correlated sort
(`sort=$.characteristic[?(@.name == 'price')].value`) — all lowered to native SQL/JSON path:
`filter=` as the `payload @? ?::jsonpath` operator, which a GIN index on the payload can serve,
when the filter has an equality in every `||` branch, and otherwise as the function
`jsonb_path_exists(payload, ?::jsonpath)` (see "Indexes for a JSONB-backed entity"; an array
correlation is `exists(@.characteristic[*] ? (...))`), and sorts as
`jsonb_path_query` calls. No aggregation stage, no cross-table joins.

For SQL fragments the toolkit doesn't cover (custom scoring, materialised-view lookups),
compose your own `JsonbClause` and AND / OR it with the translator's output:

```java
JsonbClause where = splitAwareTranslator.translate(ProductOrder.class, filter);
JsonbClause tenant = JsonbClause.of("tenant_id = ?", currentTenantId());
JsonbClause combined = where.and(tenant);
executor.findAll(ProductOrder.class, combined, sort, pageable, fieldType);
```

### 14) Master-detail split — Mongo

> **Module required**: `tmf630-toolkit-mongo-split-collection`. Enables mode 3 from the
> [Backend modes](#backend-modes-supported) list. Requires MongoDB 4.0+; for atomic
> multi-collection writes across a parent + its children under
> `@Transactional`, a replica set with a `MongoTransactionManager` is required
> (standalone Mongo runs the writes non-atomically — documented caveat).

Some TMF resources have a child collection that can grow to a size that makes storing
it inline impractical — canonically `ProductOrder.productOrderItem`, 500+ items per
parent. This module lets you lift the child collection into a companion Mongo
collection with a `parentId` back-reference and per-parent `itemOrder` index, while
keeping the TMF-630 URL contract intact.

#### Setup

1. Add the module:
   ```xml
   <dependency>
     <groupId>org.opentmf.query</groupId>
     <artifactId>tmf630-toolkit-mongo-split-collection</artifactId>
   </dependency>
   ```
2. Mark the parent domain document `@Tmf630MongoSplitBacked` and declare each split
   field with `@Tmf630MongoSplitCollection`:
   ```java
   @Document("productOrder")
   @Tmf630MongoSplitBacked
   public class ProductOrder {
     @Id String id;
     String status;

     @Tmf630MongoSplitCollection(
         childCollection = "productOrderItem",
         childType = ProductOrderItem.class,
         maxInlineItems = 100)
     List<ProductOrderItem> productOrderItem;
   }
   ```
3. Bootstrap discovers `@Tmf630MongoSplitBacked` via `MongoMappingContext`. All
   runtime components (write executor, read merger, split-aware filter translator with
   its three pipeline shapes, split-child counter) auto-configure.

#### Level 1 (easiest) — list endpoint via the router

```java
@RestController
@RequestMapping("/productOrder")
class ProductOrderController {

  private final MongoOperations mongoOperations;
  private final MongoSplitAwareFilterTranslator router;
  private final Tmf630MongoSplitReadMerger merger;

  ProductOrderController(
      MongoOperations mongoOperations,
      MongoSplitAwareFilterTranslator router,
      Tmf630MongoSplitReadMerger merger) {
    this.mongoOperations = mongoOperations;
    this.router = router;
    this.merger = merger;
  }

  @GetMapping
  @Tmf630Response
  Page<ProductOrder> list(
      @RequestParam(required = false) String filter,
      Pageable pageable) {
    SplitAwareAggregation packaged = router.route(ProductOrder.class, filter);
    List<ProductOrder> parents;
    if (packaged == null) {
      // parent-only filter (or blank) — use your normal repository / filter path
      parents = mongoOperations.findAll(ProductOrder.class, "productOrder");
    } else {
      parents = mongoOperations
          .aggregate(packaged.pipeline(), packaged.targetCollection(), ProductOrder.class)
          .getMappedResults();
    }
    merger.mergeAll(parents);   // populate split fields inline (capped at maxInlineItems)
    return new PageImpl<>(parents, pageable, parents.size());
  }
}
```

The router picks between the three pipeline shapes (parent-first `$lookup`, item-first,
`$unionWith`) based on the filter's decomposition — no shape choice for the caller.

#### Level 2 — sub-endpoint controller for the tail

When `maxInlineItems` is reached, clients access the rest via the sub-endpoint. Extend
the base:

```java
@RestController
@RequestMapping("/productOrder/{parentId}/productOrderItem")
public class ProductOrderItemSubController
    extends Tmf630MongoSubResourceController<ProductOrderItem, ProductOrder> {
  public ProductOrderItemSubController(
      MongoOperations mongoOperations, MongoSplitEntityRegistry registry) {
    super(mongoOperations, registry, ProductOrderItem.class, ProductOrder.class);
  }
}
```

`GET /` (paged children ordered by `itemOrder`) and `GET /{itemId}` (single child, 404
otherwise) are inherited. `@Tmf630Response` is on the base handlers, so pagination
headers, `fields=`, and TMF status codes apply by default.

#### Level 2 — writes via the write executor

```java
Tmf630MongoSplitWriteExecutor writeExecutor;   // auto-configured

// POST / full-doc PATCH: atomic parent-upsert + child replace.
writeExecutor.saveWithSplits(productOrder);

// JSON-Patch add /productOrderItem/-: single-child append.
writeExecutor.appendChild(ProductOrder.class, "PO-1", newItem);

// JSON-Patch replace /productOrderItem/i-42 (one child): payload update only.
writeExecutor.updateChild(ProductOrder.class, "PO-1", "i-42", modifiedItem);

// JSON-Patch remove /productOrderItem/i-42: one-child delete.
writeExecutor.removeChild(ProductOrder.class, "PO-1", "i-42", ProductOrderItem.class);

// Diff-based full-doc PATCH: only touches children that changed.
writeExecutor.saveWithSplitsReconciled(productOrder);
```

#### Level 2 — truncation-signal header

If a client asked for the full child list via `fields=id,productOrderItem`, they get up
to `maxInlineItems` items back. Use `Tmf630MongoSplitChildCounter` to add an
`X-Total-Count-<ChildName>` header so clients can detect and page through the tail:

```java
Tmf630MongoSplitChildCounter counter;   // auto-configured

ChildCountInfo info = counter.count(ProductOrder.class, id, ProductOrderItem.class);
if (info.truncated()) {
  response.setHeader("X-Total-Count-ProductOrderItem", String.valueOf(info.trueCount()));
}
```

#### Level 3 (advanced) — pick a specific pipeline shape

The router is the default. Callers with measured perf reasons can force a specific
shape:

- **Parent-first `$lookup`** — good default; single round trip, works for all AND-shaped
  filters. `router.route(...)` picks this automatically for AND with split refs.
  ```java
  Aggregation pipeline = router.translateAsPipeline(ProductOrder.class, filter);
  mongoOperations.aggregate(pipeline, "productOrder", ProductOrder.class);
  ```
- **Item-first `$group + $lookup`** — better when the parent set is large and the child
  filter is very selective. Single split, no parent-only conjunct.
  ```java
  SplitAwareAggregation packaged =
      router.translateAsItemFirstAggregation(ProductOrder.class, filter);
  mongoOperations.aggregate(packaged.pipeline(), packaged.targetCollection(), ProductOrder.class);
  ```
- **`$unionWith`** — OR across parent + split (transaction-forbidden in Mongo; must
  execute outside `@Transactional`).
  ```java
  SplitAwareAggregation packaged =
      router.translateAsUnionWithAggregation(ProductOrder.class, filter);
  mongoOperations.aggregate(packaged.pipeline(), packaged.targetCollection(), ProductOrder.class);
  ```
- **Custom inner-predicate grammar** — swap in your own
  `MongoInnerPredicateTranslator` bean to support constructs beyond the default
  `SimpleMongoInnerPredicateTranslator` (regex, existence, functions).
- **Custom pipeline builder** — implement `MongoSplitPipelineBuilder` and register it
  as a `@Bean` overriding `MongoSplitPipelineBuilder` — the router will use yours for
  the parent-first shape.

### 15) Master-detail split — PostgreSQL JSONB

> **Module required**: `tmf630-toolkit-jsonb` (same module as base JSONB — split is
> opt-in per entity). Enables mode 5 from the
> [Backend modes](#backend-modes-supported) list.

Structurally parallel to §14 (Mongo split). Where §14 uses a companion Mongo collection
with `parentId` back-reference, §15 uses a companion Postgres table with `parent_id` FK,
composite PK `(parent_id, item_id)`, and per-parent `item_order` index. Writes are
transactional multi-table; reads assemble the merged view server-side.

#### Setup

1. The `tmf630-toolkit-jsonb` dependency (from §13) is enough — no separate module.
2. Declare each split field on the domain POJO with `@Tmf630JsonbSplitCollection`:
   ```java
   public class ProductOrder {
     private String id;
     private String status;

     @Tmf630JsonbSplitCollection(
         childTable = "product_order_item",
         childType = ProductOrderItem.class,
         maxInlineItems = 100)
     private List<ProductOrderItem> productOrderItem;
     // ... other fields
   }
   ```
3. The row entity (§13 step 2) is unchanged. The split field is stripped from the row's
   `payload` at write time and lives in the companion table instead.

#### Level 1 (easiest) — list endpoint via the split-aware translator

```java
@RestController
@RequestMapping("/productOrder")
class ProductOrderController {

  private final Tmf630JsonbFilterExecutor executor;
  private final JsonbSplitAwareFilterTranslator translator;

  // ...constructor
  @GetMapping
  @Tmf630Response
  Page<ProductOrder> list(
      @RequestParam(required = false) String filter,
      TmfSort sort,
      Pageable pageable) {
    JsonbClause where = translator.translate(ProductOrder.class, filter);
    return executor.findAll(ProductOrder.class, where, sort, pageable, fieldType);
  }
}
```

Identical shape to §13. The difference is invisible at the call site — the translator
handles both parent-only and split-touching filters uniformly. On the wire it emits
`payload @? ?::jsonpath` for parent-only clauses, `EXISTS(SELECT 1 FROM
product_order_item WHERE parent_id = product_order_row.id AND payload @? ?::jsonpath)`
for split correlations, and composes them with SQL `AND`/`OR` when the filter mixes both.

#### Level 2 — sub-endpoint controller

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

Same shape as the Mongo sub-endpoint. `@Tmf630Response` is on the base handlers.

#### Level 2 — writes via the write executor

```java
Tmf630JsonbWriteExecutor writeExecutor;   // auto-configured

// POST / full-doc PATCH — atomic parent-UPSERT + child DELETE+INSERT under @Transactional.
writeExecutor.saveWithSplits(productOrder);

// JSON-Patch add /productOrderItem/-.
writeExecutor.appendChild(ProductOrder.class, "PO-1", newItem);

// JSON-Patch replace / remove / reindex — all present, same signatures as §14.
writeExecutor.updateChild(ProductOrder.class, "PO-1", "i-42", modifiedItem);
writeExecutor.removeChild(ProductOrder.class, "PO-1", "i-42", ProductOrderItem.class);
writeExecutor.reindexChildren(ProductOrder.class, "PO-1", ProductOrderItem.class);

// Diff-based full-doc PATCH — INSERT/UPDATE/DELETE only what changed.
writeExecutor.saveWithSplitsReconciled(productOrder);
```

Atomicity: `@Transactional` wraps parent + all children in one Postgres transaction —
FK integrity enforced by Postgres, cascade delete on parent removes the children too.

#### Level 2 — truncation-signal header

Same pattern as §14, JSONB variant:

```java
Tmf630JsonbSplitChildCounter counter;   // auto-configured

ChildCountInfo info = counter.count(ProductOrder.class, id, ProductOrderItem.class);
if (info.truncated()) {
  response.setHeader("X-Total-Count-ProductOrderItem", String.valueOf(info.trueCount()));
}
```

#### Level 3 (advanced) — hand-composed SQL fragments

The JSONB translator returns `JsonbClause` values (SQL fragment + JDBC params). Compose
directly for constructs the translator doesn't emit — tenant scoping, materialised-view
lookups, custom scoring:

```java
JsonbClause where = translator.translate(ProductOrder.class, filter);
JsonbClause tenant = JsonbClause.of("tenant_id = ?", currentTenantId());
JsonbClause combined = where.and(tenant);
executor.findAll(ProductOrder.class, combined, sort, pageable, fieldType);
```

The full `filter=` grammar (compound `&&`/`||`, array correlation, `length()`,
positional index, regex, top-level OR) is available; the split-aware translator handles
the routing to `EXISTS` subqueries where needed.

### 16) Entity versioning (TMF-630 Part 4 §2)

> **Module homes**: cross-backend types in `tmf630-toolkit-paging-sorting-core` (no
> extra dependency to add — you already have it). Per-backend resolver implementations
> live in `tmf630-toolkit-jpa-correlated-sort` (JPA), `tmf630-toolkit-mongo-aggregation`
> (Mongo), and `tmf630-toolkit-jsonb` (JSONB). Enabling versioning on a backend means
> adding the relevant module and annotating your entity.

TMF-630 Part 4 §2 defines a resource-versioning pattern where the same logical entity
can exist in multiple concurrent versions (canonically ProductOffering, where the same
`VirtualStorage` id may exist at versions 1.0, 2.0, and 3.0 simultaneously). The URL
form `/{id}:(version=X)` addresses a specific version; `/{id}` (no version) resolves
to the current (latest) version by default.

The toolkit provides two pieces:

- A `TmfVersionedId` record + argument resolver that parses the path form.
- A `Tmf630VersionResolver` bean that fetches "latest per logical id" or "specific
  (id, version)" per your entity's declared `VersionOrder`.

#### Level 1 (easiest) — GET handler with automatic latest/specific dispatch

Annotate the domain type with `@Tmf630Versioned`, declare `TmfVersionedId` on your
path variable, and let the resolver handle both URL shapes:

```java
@Document("productOffering")
@Tmf630Versioned(versionOrder = VersionOrder.SEMVER)   // or NUMERIC_STRING, or LEX
public class ProductOffering {
  @Id String id;
  String version;
  // ...
}

@RestController
@RequestMapping("/productOffering")
class ProductOfferingController {
  private final Tmf630VersionResolver versionResolver;   // autowired — one bean

  @GetMapping("/{ref}")
  @Tmf630Response
  ProductOffering getOne(@PathVariable("ref") TmfVersionedId ref) {
    return versionResolver
        .resolveOrLatest(ProductOffering.class, ref)
        .orElseThrow(() -> new NotFoundException(ref.id()));
  }
}
```

Same handler serves both `/productOffering/VirtualStorage` (returns latest) and
`/productOffering/VirtualStorage:(version=1.0)` (returns exactly that version).

#### Level 2 — reuse the resolver in PATCH / DELETE handlers

Because the resolver is a plain bean method, the same lookup logic works in your
write handlers with zero extra glue:

```java
@PatchMapping("/{ref}")
ProductOffering patch(@PathVariable("ref") TmfVersionedId ref, @RequestBody Patch body) {
  ProductOffering target = versionResolver
      .resolveOrLatest(ProductOffering.class, ref)
      .orElseThrow(() -> new NotFoundException(ref.id()));
  return writer.applyPatch(target, body);
}

@DeleteMapping("/{ref}")
ResponseEntity<Void> delete(@PathVariable("ref") TmfVersionedId ref) {
  ProductOffering target = versionResolver
      .resolveOrLatest(ProductOffering.class, ref)
      .orElseThrow(() -> new NotFoundException(ref.id()));
  writer.delete(target);
  return ResponseEntity.noContent().build();
}
```

Per Part 4 §2.5, PATCH `/id` (no version) targets the latest; PATCH `/id:(version=X)`
targets a specific version. Same URL shape as GET, same resolver dispatch.

#### Choosing `VersionOrder`

Pick per the shape your writer stores. Three modes:

| Mode | Values it handles | How it's ordered | Perf profile |
|---|---|---|---|
| `LEX` (default) | Any string, but only lex-safe ones give intuitive results | SQL/BSON native `ORDER BY` (lexicographic) | Single-row DB fetch |
| `NUMERIC_STRING` | `"0", "1", "13", "28"` (DNext convention) | Parses each to `long`, compares numerically | Fetch-all + JVM sort |
| `SEMVER` | `"1.0", "1.9", "1.10", "2.3.1"` | Dot-split, component-wise integer compare | Fetch-all + JVM sort |

**Perf note.** `NUMERIC_STRING` and `SEMVER` fetch every row for the logical id and
sort in-JVM (no portable SQL/BSON comparator gives the right answer without dialect-
specific `CAST` or aggregation trickery). Cost is O(N) rows per lookup where N is the
number of versions per logical id. Typical PLM domains have N in the single digits —
fine. If you model something like time-series versioning (thousands of versions per
id), consider a different pattern.

#### The URL grammar exactly

Only these two shapes are accepted. Everything else returns 400:

- `<id>` — bare logical id, no version.
- `<id>:(version=<value>)` — colon-prefixed, lowercase `version` keyword, value inside
  parentheses.

The typo spellings that appear in the Part 4 §2.5 example — `/X(Version=1.0)`
(missing colon) and `/X:(Version=1.0)` (uppercase `Version`) — are rejected on
purpose. The parser is strict so consumers can't accidentally rely on lenient
behaviour we'd then have to preserve forever.

#### Query-parameter fallback: `?version=N`

The argument resolver also accepts the version as a query parameter when the path
segment doesn't carry a `:(version=…)` suffix. Precedence: **the path form always
wins whenever it carries a version.** Any conflicting `?version=…` is silently
ignored — the developer opted into `TmfVersionedId` on the handler signature, so
either shape produces a valid reference and a mismatched query is treated as
noise, not a conflict.

| Request | Bound `TmfVersionedId` |
|---|---|
| `GET /orders/42:(version=1.0)` | `id=42`, `version=1.0` (path only) |
| `GET /orders/42?version=1.0` | `id=42`, `version=1.0` (query fills in) |
| `GET /orders/42:(version=1.0)?version=2.0` | `id=42`, `version=1.0` (path wins, query ignored) |
| `GET /orders/42` | `id=42`, `version=empty` (resolver returns latest) |
| `GET /orders/42?version=` *(blank)* | `id=42`, `version=empty` |

This suits clients that want to send a default `?version=…` on every call without
tracking whether the path already pins a version — the path takes precedence on the
handful of endpoints where it matters, the query supplies it on all the others.

#### Level 3 (advanced) — non-default field names

If your entity's logical-id field or version field isn't named `id` / `version`,
declare them on the annotation:

```java
@Entity
@Tmf630Versioned(idField = "logicalKey", versionField = "revision",
                 versionOrder = VersionOrder.SEMVER)
public class SpecEntity { ... }
```

The resolver reads the metadata at bootstrap and builds its lookup query
accordingly.

#### What's deliberately NOT built

Kept explicit — the toolkit is a query-side helper, not a full lifecycle framework:

- **POST "create new version" write helper** — application concern. A DB unique
  index or composite PK on `(id, version)` enforces uniqueness at the storage layer;
  the developer's existing write path handles conflicts.
- **PATCH "target specific version" write helper** — the resolver returns the target
  row; the developer's existing write path applies the change. No new write
  executor.
- **RBAC per §2.6** (admin sees all versions, others see latest) — access control is
  out of scope for a query-side toolkit. Wire it in your own security layer; the
  resolver can be called after your access-check passes. If you're looking for a
  Spring Boot Bearer-token / OpenID Connect solution that matches the same
  declarative-configuration style as this toolkit, the sibling library
  [`opentmf/openid-rbac-security`](https://github.com/opentmf/openid-rbac-security)
  ships route-level role gates via `application.yml` — pairs cleanly with §2.6
  where different roles see different version subsets.

### 17) Undeclared query parameters (3.5.0)

> **Module homes**: `tmf630-toolkit-paging-sorting-core` (interceptor, annotations,
> `Tmf630DeclaredQueryParameters`, `Tmf630QueryParameterContract`) and
> `tmf630-toolkit-paging-sorting-autoconfigure` (wiring). Opt-in: the default
> `on-undeclared: IGNORE` registers nothing, so the 3.5.0 bump changes no request.

Spring MVC ignores any query parameter that no handler argument binds. On a list the
TMF-630 filter grammar already refuses unknown names (`on-unknown-field: REJECT`). On a
hand-written read nothing does, so a misspelt parameter gives a confidently wrong answer:
`GET /templates/content?variantKey=winback` answers `200` with the *default* variant (the
parameter is `variant`), and `?rendtion=customer` serves the masked rendition.

`Tmf630UndeclaredQueryParameterInterceptor` closes that gap for every other handler. It
judges `GET`/`HEAD` requests against the handler's **declared set**, which is read off the
handler's own signature, so the check and the binding cannot disagree:

```yaml
opentmf:
  tmf630:
    undeclared-query-params:
      on-undeclared: REJECT   # IGNORE (default) | WARN | REJECT
```

| Mode     | Undeclared name on a judged read                                                    |
| -------- | ----------------------------------------------------------------------------------- |
| `IGNORE` | Served, as Spring always did. The interceptor is not registered at all.            |
| `WARN`   | Served. The names are logged at `WARN`, and a counter is incremented (below).       |
| `REJECT` | `400` before any argument resolver or the handler runs.                            |

Use `WARN` for one release before `REJECT`. It is the caller audit: every caller still
sending a name the route does not take shows up in the log, by route, before anything
breaks.

#### What a handler declares

| Signature element                                                       | Declares                       |
| ----------------------------------------------------------------------- | ------------------------------ |
| `@RequestParam` (by `name`/`value`, else the compiled name)             | that name                      |
| A non-annotated simple-typed argument (Spring's default binding)        | its compiled name              |
| `Pageable` / `TmfRichPageable`                                          | `offset`, `limit`, `sort`      |
| `Sort` / `TmfSort`                                                      | `sort`                         |
| `TmfVersionedId`                                                        | `version` (its query fallback) |
| `@Tmf630Response` on the method or its type (implementation or API interface) | `fields`                 |
| `@Tmf630PassThrough({...})`                                             | those names                    |
| `@Tmf630AcceptsQueryParameters({...})` on the method or its type        | those names                    |

These argument kinds read **nothing** from the query string, so they leave a handler
judged: `@PathVariable`, `@MatrixVariable`, `@RequestHeader`, `@RequestBody`,
`@RequestPart`, `@CookieValue`, `@RequestAttribute`, `@SessionAttribute`, `@Value`,
`Principal`/`Authentication` (and Spring Security's `@AuthenticationPrincipal` /
`@CurrentSecurityContext`), the servlet response and its streams, `HttpSession`, `Locale`,
`TimeZone`, `ZoneId` and `HttpMethod`.

Three rulings are built in:

- **`fields` is declared wherever the `@Tmf630Response` projection runs**, and only
  there. A read without the annotation refuses `fields=`.
- **A `Pageable` declares what the paging resolvers read: `offset`, `limit` and `sort`.**
  Spring's `page`/`size` are *not* declared, and `REJECT` refuses them, on TMF-630 lists
  too since 3.5.1 (below). The plain-`Pageable` resolver still honours them as a fallback,
  but that fallback is a Spring leftover and a later major stops reading them. TMF-630
  contracts page with `offset`/`limit` only.
- **Nothing is allowed globally.** There is no property that exempts a name everywhere,
  for the same reason `@Tmf630PassThrough` has none. Exemptions are per handler.

#### Handlers that are not judged (open)

- **TMF-630 lists, except for `page` and `size` (3.5.1).** A handler with a filter
  terminal (`Predicate`, `@QuerydslPredicate`, `JsonbClause`, `@Tmf630JsonbFilter`) owns
  its query string through the filter grammar, which refuses unknown names in its own
  words. These are detected by class name, so core depends on neither QueryDSL nor the
  jsonb module. The grammar skips Spring's bare `page` and `size` as reserved, though, so
  they reach the paging resolver unjudged, on exactly the routes callers page the most. A
  `TmfRichPageable` list ignores both and serves its default limit. A plain-`Pageable` list
  reads them through Spring's fallback, a grammar the TMF-630 contract does not declare.
  The guard therefore refuses those two names on a list, by name (`WARN` logs and counts
  them). Neither is a TMF-630 name, and
  neither is a filter without an explicit operator: `size.eq=M` stays a filter on a field
  named `size`. A list that binds one of them itself (`@RequestParam("size")`,
  `@Tmf630PassThrough({"size"})`, `@Tmf630AcceptsQueryParameters`) keeps it. A list with
  an argument the guard cannot see into is left alone unless it names its vocabulary:

  ```
  unknown query parameters 'page', 'size' — GET /sampleRecord is a TMF-630 list, which pages with offset and limit
  ```
- **Arguments the guard cannot see into.** These are a catch-all `@RequestParam Map` /
  `MultiValueMap` (no name), the raw `HttpServletRequest`/`WebRequest`, a
  `@ModelAttribute` object, and any argument type the guard does not recognise. Each of
  them may read any name. Name the vocabulary to have such a handler judged:

  ```java
  @GetMapping("/ops/engine/incidents")
  @Tmf630AcceptsQueryParameters({"processInstanceId", "incidentType", "limit"})
  List<Incident> incidents(@RequestParam MultiValueMap<String, String> query);
  ```

  The annotation never closes a TMF-630 list. On a list it only decides which of `page` /
  `size` the handler keeps.
- **`@Tmf630AcceptsAnyQueryParameter`** on a method or type. This is for callers the
  service does not control, such as a gateway's delivery-report callback.

An argument filled by your own `HandlerMethodArgumentResolver` is "unrecognised", so it
leaves its handler open. Tell the guard what it reads, in one of two ways:

```yaml
opentmf.tmf630.undeclared-query-params.non-query-arguments:
  - com.acme.web.OptionalJsonBody      # an annotation or a type that reads no query name
```

```java
@Bean
Tmf630QueryArgumentClassifier tenantClassifier() {   // or: what it DOES read
  return parameter -> parameter.getParameterType() == TenantScope.class
      ? Tmf630QueryArgument.named("tenant")
      : null;
}
```

#### The refusal

`REJECT` throws `TmfUndeclaredQueryParameterException`, a
`ServletRequestBindingException` (status `400`). Its message names the undeclared
parameter(s), the route pattern and the declared set. The same text is the problem
detail:

```
unknown query parameter 'variantKey' — GET /templates/content takes only docId, lang, variant
```

The toolkit's `Tmf630UndeclaredQueryParameterExceptionHandler` renders it in the TMF-630
error shape, like the other toolkit rejections (`"reason": "Unknown query parameter."`).
A service that renders request-binding errors as `ProblemDetail` switches that handler
off. Its own `ResponseEntityExceptionHandler` (or Spring's default resolver) then renders
the exception, with the message above as `detail`:

```yaml
opentmf.tmf630.undeclared-query-params.exception-handler.enabled: false
```

The query-limits guard runs first, so an oversize value is refused as *too long* before
its name is judged.

#### `WARN`: the log and the counter

Each warned request logs the same sentence at `WARN`, with control characters
neutralised. When a `MeterRegistry` is present, it also increments
`opentmf.tmf630.undeclared.query.params`, tagged `method`, `uri` (the route pattern) and
`outcome` (`warned`/`rejected`). The parameter names are never tags, because the caller
chooses them. Implement `Tmf630UndeclaredQueryParameterListener` to receive the events
yourself.

#### Handler ↔ OAS parity in the contract tests

The guard enforces the signature, not the OpenAPI document. `Tmf630QueryParameterContract`
compares the two. It walks the application's `RequestMappingHandlerMapping`, derives each
GET route's declared set with the application's own rules, and compares every judged
route with the `in: query` parameters of its OAS `get` operation. Path-item-level
parameters are included, local `$ref`s are resolved, and template-variable names are
ignored:

```java
@SpringBootTest
class QueryParameterContractTests {

  @Autowired ApplicationContext context;

  @Test
  void everyJudgedReadDeclaresExactlyWhatItsOperationDeclares() throws IOException {
    try (InputStream oas = getClass().getResourceAsStream("/openapi/my-service.oas.yaml")) {
      Tmf630QueryParameterContract contract =
          Tmf630QueryParameterContract.of(context)
              .handlers(handler -> handler.getBeanType().getName().startsWith("com.acme."));
      assertThat(contract.drift(Tmf630QueryParameterContract.readYaml(oas))).isEmpty();
      // the only reads left unjudged are the TMF-630 lists
      assertThat(contract.openRoutes())
          .containsExactlyInAnyOrder("GET /widgets → WidgetController#list");
    }
  }
}
```

A drift entry maps `GET /history → HistoryController#list` to `handler [limit, offset,
sort] vs contract [limit, offset]`. The fix is in the OAS: declare `sort` (and `fields`)
wherever the server accepts them, rather than relaxing the guard.
`Tmf630DeclaredQueryParameters.of(HandlerMethod)` exposes the built-in derivation for any
other check. `readYaml` needs SnakeYAML, which every Spring Boot application already has.

Only Spring MVC `@RequestMapping` handlers are judged. Functional endpoints, static
resources and actuator endpoints are not `HandlerMethod`s and pass untouched.

### 18) Meters for the queries behind a list (3.7.0)

Every TMF-630 list answers `X-Total-Count`, so beside the page the matching rows have to be
counted. On a large table that second query can cost more than the page itself. When the
application has a Micrometer `MeterRegistry` bean, the toolkit records it. There is nothing to switch on,
and without a registry nothing is registered. The statements sent to the database are the
same either way.

| Meter | Type | Tags | Records |
| --- | --- | --- | --- |
| `opentmf.tmf630.total.count.query` | timer | `entity`, `outcome` (`success` / `error`) | each total-count query |
| `opentmf.tmf630.jsonb.undeclared.sorts` | counter | `entity` | each JSONB list sorted on a path without a declared column |

In Prometheus they are `opentmf_tmf630_total_count_query_seconds_count`, `_sum` and `_max`,
and `opentmf_tmf630_jsonb_undeclared_sorts_total`.

#### Which lists are recorded

The lists whose count the toolkit runs itself:

- the correlated-sort executors, `Tmf630JpaCorrelatedSortExecutor` and
  `Tmf630MongoCorrelatedSortExecutor`;
- `Tmf630JsonbFilterExecutor`;
- the child lists of `Tmf630JsonbSubResourceController` and `Tmf630MongoSubResourceController`.

**A list read with `repository.findAll(predicate, pageable)` is not recorded.** Spring Data
runs that count, and the toolkit sees only the finished page. Spring Boot's own timer
`spring.data.repository.invocations` measures such a call as a whole, page and count together.

#### The tags

- `entity` comes from the application's code, never from a request, so the number of series is
  bounded: at most two timers and one counter per entity, each created on its first event.
  - JPA: the entity's name, `@Entity(name = …)`, else the class name.
  - JSONB: the same, of the **row** entity. Two row entities may hold domain classes of the
    same name.
  - MongoDB: the document class's name. The collection name is not used, because it can be
    computed per request.
  - A child list: `<parent>.<field>`, for example `ProductOrderRow.productOrderItem`.
- `outcome` is `error` when the count query threw, for example on a statement timeout. The
  exception reaches the caller unchanged.

The timer's own count is the number of lists asked with a total. It publishes no histogram;
Spring Boot's `management.metrics.distribution.percentiles-histogram` adds one, and
`management.metrics.enable.opentmf.tmf630.total.count.query: false` switches the meter off.

#### Sorts without a declared column

`opentmf.tmf630.jsonb.undeclared.sorts` counts a list once when at least one of its sort terms
is not served by a
[`@Tmf630JsonbColumn`](#a-payload-field-in-a-real-column-tmf630jsonbcolumn-since-360).
PostgreSQL then sorts by a value it reads from every matching payload, unless an expression
index serves the sort. So the counter shows where a declared column may help, not that a list
was slow. A JSONPath or simple-rich sort is never served by a column and always counts.

**Filters are not counted.** A filter reaches the executor as a finished SQL clause, which may
also hold conditions the application added, and the clause does not say which paths it was
built from.

#### When it stays silent, and your own listener

- With several `MeterRegistry` beans and no primary one, nothing is recorded, because there is
  no telling which to use. Spring Boot Actuator makes its composite registry the primary one.
- The meters live in `tmf630-toolkit-paging-sorting-autoconfigure`, which
  `tmf630-toolkit-all` includes.
- Implement `Tmf630ListQueryListener` as a bean to receive the same events yourself, with or
  without Micrometer. It runs on the request's thread. What it throws is logged at `WARN` and
  never fails the list.
- An executor you construct yourself reports to nobody unless you pass the listeners to its new
  constructor.

## Reference

### Module layout

| Module                                             | Description                                                                          |
| -------------------------------------------------- | ------------------------------------------------------------------------------------ |
| `tmf630-toolkit-paging-sorting-core`               | Paging, sorting, field selection (no Boot dependency)                                |
| `tmf630-toolkit-paging-sorting-autoconfigure`      | Spring Boot auto-configuration for paging/sorting                                    |
| `tmf630-toolkit-attribute-filtering-core`          | Attribute filtering to QueryDSL `Predicate` (no Boot dependency). Also hosts the shared `TmfSplitFilterDecomposer` used by both split-collection modules. |
| `tmf630-toolkit-attribute-filtering-autoconfigure` | Spring Boot auto-configuration for filtering                                         |
| `tmf630-toolkit-mongo-aggregation`                 | **Optional.** Correlated-sort `Aggregation` executor for MongoDB-backed services     |
| `tmf630-toolkit-jpa-correlated-sort`               | **Optional (3.0.0).** Simple-rich correlated-sort executor for JPA-backed services against JOIN-mapped collections (§12 / §10 in the capability matrix). |
| `tmf630-toolkit-jsonb`                             | **Optional (3.0.0).** PostgreSQL-with-JSONB backend: full TMF-630 query contract against a Postgres `payload jsonb` column via native SQL/JSON path. Ships the `@Tmf630JsonbBacked` / `@Tmf630JsonbSplitCollection` annotations, the read executor + write executor + split-aware filter translator + sub-endpoint base class + split-child counter. See handbook §13 (base) and §15 (master-detail split). |
| `tmf630-toolkit-mongo-split-collection`            | **Optional (3.0.0).** MongoDB master-detail split: `@Tmf630MongoSplitBacked` / `@Tmf630MongoSplitCollection` annotations, write executor, read merger, sub-endpoint base class, split-aware filter translator with three aggregation shapes (parent-first `$lookup`, item-first `$group+$lookup`, `$unionWith` for OR), and a router that picks the right shape per request. See handbook §14. |
| `tmf630-toolkit-all`                               | Convenience artifact depending on both filtering autoconfigure modules               |

The four core+autoconfigure modules are intentionally **DB-agnostic in production
scope** — they declare only `querydsl-core`, `spring-web`, `spring-data-commons`, and
`json-path`. JPA-only and other non-Mongo consumers pay no Mongo dependency cost.

`tmf630-toolkit-mongo-aggregation` is an opt-in module that ships `spring-data-mongodb`
and `querydsl-mongodb` as production dependencies. Add it only when your service uses
MongoDB and wants the correlated-sort features (JSONPath / simple-rich grammar with
`$let` / `$filter` / `$first` aggregation pipelines).

### Configuration prefixes

| Prefix                               | Purpose                                                    |
| ------------------------------------ | ---------------------------------------------------------- |
| `opentmf.tmf630.paging`              | Paging/sorting behaviour                                   |
| `opentmf.tmf630.query-limits`        | Request-side query-string / parameter length guard (3.3.0) |
| `opentmf.tmf630.undeclared-query-params` | Undeclared query-parameter guard (3.5.0)              |
| `opentmf.tmf630.attribute-filtering` | Query filter parsing and rules                             |
| `opentmf.tmf630.field-selection`     | `@Tmf630Response` field selection behaviour                |
| `opentmf.tmf630.mongo-aggregation`   | Correlated-sort behaviour (mongo-aggregation module only)  |

#### Common paging properties

| Property                                                    | Default | Purpose                                                                 |
| ----------------------------------------------------------- | ------- | ----------------------------------------------------------------------- |
| `opentmf.tmf630.paging.enabled`                             | `true`  | Master switch                                                           |
| `opentmf.tmf630.paging.default-limit`                       | `50`    | Applied when the request omits `limit`                                  |
| `opentmf.tmf630.paging.max-limit`                           | `500`   | Upper bound on `limit`; requests above are clipped                      |
| `opentmf.tmf630.paging.strict-mode`                         | `true`  | If `true`, out-of-range offsets 416; if `false`, they return an empty page |
| `opentmf.tmf630.paging.allow-nested-sort-properties`        | `false` | Whether `sort=parent.child` is allowed                                  |
| `opentmf.tmf630.paging.sort-allowlist`                      | empty   | List of allowed sort field names; empty means unrestricted              |
| `opentmf.tmf630.paging.link.max-param-value-length`         | `256`   | Longest single query-parameter value the pagination `Link` header will echo; any longer value omits the header (3.3.0) |
| `opentmf.tmf630.paging.link.max-length`                     | `2048`  | Longest `Link` header value emitted; a longer one is omitted (3.3.0)  |
| `opentmf.tmf630.paging.nulls-last`                          | `false` | If `true`, every plain sort order is decorated with `Sort.Order.nullsLast()` — null-valued rows sort last regardless of ASC/DESC direction. Cross-backend parity with Mongo's 2.1.1 nulls-last handling. Hibernate emits explicit `NULLS LAST` SQL only when it differs from the dialect default (elided on Postgres ASC, emitted on Postgres DESC); non-native dialects fall back to a synthetic `CASE WHEN` sort key (index-scan cost implications on large tables) |

#### Query-limit properties (3.3.0)

| Property                                                    | Default | Purpose                                                                 |
| ----------------------------------------------------------- | ------- | ----------------------------------------------------------------------- |
| `opentmf.tmf630.query-limits.enabled`                       | `true`  | Master switch for the request-side guard; independent of `paging.enabled` |
| `opentmf.tmf630.query-limits.max-query-string-length`       | `4096`  | Longest raw query string accepted; longer answers `414 URI Too Long`    |
| `opentmf.tmf630.query-limits.max-param-value-length`        | `2048`  | Longest single raw parameter value accepted; longer answers `400`       |

Lengths are measured on the query string as received (encoded form), never on a form
body. The defaults are generous on purpose: `2048` equals
`attribute-filtering.json-path-filter.max-length`, so no `filter=` accepted today is newly
rejected, and `4096` is half of Tomcat's request-line ceiling, so the typed TMF error is
reached before the container's untyped one.

#### Undeclared query-parameter properties (3.5.0)

| Property                                                                | Default  | Purpose                                                                 |
| ----------------------------------------------------------------------- | -------- | ----------------------------------------------------------------------- |
| `opentmf.tmf630.undeclared-query-params.on-undeclared`                  | `IGNORE` | `IGNORE` (not registered), `WARN` (served, logged, counted) or `REJECT` (`400`) — see [§17](#17-undeclared-query-parameters-350) |
| `opentmf.tmf630.undeclared-query-params.non-query-arguments`            | empty    | Argument types or annotations of your own resolvers that read no query name |
| `opentmf.tmf630.undeclared-query-params.exception-handler.enabled`      | `true`   | `false` leaves the `400` to the service's own `ProblemDetail` rendering |

#### Common filtering properties

| Property                                                                     | Default        | Purpose                                                                 |
| ---------------------------------------------------------------------------- | -------------- | ----------------------------------------------------------------------- |
| `opentmf.tmf630.attribute-filtering.enabled`                                 | `true`         | Master switch                                                           |
| `opentmf.tmf630.attribute-filtering.implicit-eq-enabled`                     | `true`         | Whether `?name=Alice` is treated as `?name.eq=Alice`                    |
| `opentmf.tmf630.attribute-filtering.implicit-eq-csv-or`                      | `true`         | Whether `?name=a,b` splits on commas                                    |
| `opentmf.tmf630.attribute-filtering.implicit-eq-semicolon-or`                | `true`         | Whether `?name=a;b` splits on semicolons                                |
| `opentmf.tmf630.attribute-filtering.combine-repeated-values`                 | `OR`           | `OR` or `AND` — how to combine repeated attribute keys                  |
| `opentmf.tmf630.attribute-filtering.allow-nested-paths-jpa`                  | `false`        | Whether `?address.city=X` is allowed on JPA-backed entities             |
| `opentmf.tmf630.attribute-filtering.allow-nested-paths-docdb`                | `true`         | Whether `?address.city=X` is allowed on Mongo-backed entities           |
| `opentmf.tmf630.attribute-filtering.regex.enabled`                           | `false`        | Whether `.regex` / `.regexi` operators are accepted                     |
| `opentmf.tmf630.attribute-filtering.regex.max-length`                        | `256`          | Max regex pattern length (on JSONB only with `opentmf.tmf630.jsonb.apply-regex-max-length=true`) |
| `opentmf.tmf630.attribute-filtering.limits.max-clauses`                      | `50`           | Max total attribute clauses in a single request                         |
| `opentmf.tmf630.attribute-filtering.limits.max-values-per-key`               | `20`           | Max values for a single attribute key                                   |
| `opentmf.tmf630.attribute-filtering.allowlist.mode`                          | `ALLOW_ALL`    | `ALLOW_ALL` or `DENY_ALL`                                               |
| `opentmf.tmf630.attribute-filtering.allowlist.entities.<EntityName>`         | —              | List of allowed fields per entity; used when mode is `DENY_ALL`         |
| `opentmf.tmf630.attribute-filtering.on-unknown-field`                        | `REJECT`       | `REJECT` (400) or `IGNORE` for unknown attribute keys                   |
| `opentmf.tmf630.attribute-filtering.on-unknown-operator`                     | `REJECT`       | `REJECT` (400) or `IGNORE` for unknown operator suffixes                |
| `opentmf.tmf630.attribute-filtering.on-unknown-json-path-field`              | `IGNORE`       | `REJECT` or `IGNORE` — Part 6 says unmatched JSONPath yields empty result |
| `opentmf.tmf630.attribute-filtering.json-path-filter.enabled`                | `true`         | Whether `?filter=$[?(...)]` is accepted                                 |
| `opentmf.tmf630.attribute-filtering.json-path-filter.max-length`             | `2048`         | Max `filter=` expression length                                         |
| `opentmf.tmf630.attribute-filtering.isnull-semantics`                        | `MISSING_ONLY` | `MISSING_ONLY` or `NULLISH` — see [null-check widening](#null-check-widening-missing_only-vs-nullish) |

#### Field selection properties

| Property                                                    | Default | Purpose                                                                 |
| ----------------------------------------------------------- | ------- | ----------------------------------------------------------------------- |
| `opentmf.tmf630.field-selection.enabled`                    | `true`  | Enables the `@Tmf630Response` auto-advice                               |
| `opentmf.tmf630.field-selection.default-depth`              | `1`     | How deep nested objects are auto-expanded when selected by name         |

#### Mongo aggregation properties (`tmf630-toolkit-mongo-aggregation` only)

| Property                                                            | Default | Purpose                                                                   |
| ------------------------------------------------------------------- | ------- | ------------------------------------------------------------------------- |
| `opentmf.tmf630.mongo-aggregation.simple-rich.default-key`          | `id`    | The field name used for the bare-value bracket form `arr[X]` in simple-rich sort terms. `arr[X]` is shorthand for `arr[<defaultKey>=X]`. Projects whose convention uses `name`, `code`, etc. flip this once globally without code changes. |

### Configuration scenarios

**Scenario 1: default behaviour (no custom config)** — safe defaults out of the box:

- Paging/sorting enabled, `default-limit=50`, `max-limit=500`, strict range checks,
  unrestricted sort fields.
- Attribute filtering enabled with implicit `eq` support (`name=alice`).
- Repeated values combined with `OR`.
- Nested paths disabled for JPA, enabled for document backends.
- Allowlist mode `ALLOW_ALL`.
- Unknown fields/operators return `400 Bad Request`.
- JSONPath `filter=` enabled with 2048-character max length.

**Scenario 2: minimal override — change only a few items:**

```yaml
opentmf:
  tmf630:
    paging:
      max-limit: 200
    attribute-filtering:
      allow-nested-paths-docdb: true
      on-unknown-operator: IGNORE
```

**Scenario 3: full non-default example:**

```yaml
opentmf:
  tmf630:
    paging:
      enabled: true
      default-limit: 25
      max-limit: 100
      strict-mode: false
      allow-nested-sort-properties: true
      sort-allowlist:
        - id
        - name
        - birthdate
    attribute-filtering:
      enabled: true
      implicit-eq-enabled: false
      combine-repeated-values: AND
      allow-nested-paths-jpa: false
      allow-nested-paths-docdb: true
      regex:
        enabled: true
        max-length: 128
      limits:
        max-clauses: 30
        max-values-per-key: 10
      allowlist:
        mode: DENY_ALL
        entities:
          Person:
            - id
            - name
            - surname
            - birthdate
            - sex
      on-unknown-field: IGNORE
      on-unknown-operator: IGNORE
      on-unknown-json-path-field: IGNORE
      json-path-filter:
        enabled: true
        max-length: 1024
```

How this behaves:

- Query parsing is strict about explicit operators (`implicit-eq-enabled=false`), so
  clients should send `field.eq=value`.
- Repeated values are treated as `AND` constraints, making filtering narrower.
- Nested-path behaviour is backend-aware (`false` for JPA, `true` for document
  entities).
- Regex operators are enabled with tighter safety limits.
- Filtering and sorting are constrained to explicit allowlists to protect exposed query
  surface.
- Unknown fields/operators are ignored to avoid hard failures when older/newer clients
  send extra parameters.
- JSONPath filtering remains available but with a tighter max expression length.

**Note:** merge mode between attribute filters and `filter=` is controlled per request
via `filter.combineWithAttributes=AND|OR` (query parameter), not via YAML.

### Backend-specific nested-path guidance (JPA vs Mongo)

Recommended operational policy:

- For JPA-backed services, keep `allow-nested-paths-jpa` disabled.
- For Mongo/document-backed services, enable `allow-nested-paths-docdb`.

Minimal examples:

```yaml
# JPA-oriented service
opentmf:
  tmf630:
    attribute-filtering:
      allow-nested-paths-jpa: false
```

```yaml
# Mongo-oriented service
opentmf:
  tmf630:
    attribute-filtering:
      allow-nested-paths-docdb: true
```

Nested-path policy is backend-aware through separate properties
(`allow-nested-paths-jpa` and `allow-nested-paths-docdb`). In mixed JPA+Mongo
applications, use explicit allowlists for tighter control.

### `filter=` JSONPath syntax (Jayway 3.x)

[Jayway JsonPath 3.x](https://github.com/json-path/JsonPath) is used **solely** as a
syntax validator: the library calls `JsonPath.compile()` to verify that the incoming
`filter=` expression is syntactically valid JSONPath. Jayway is **never** used to
evaluate the expression against a result array at runtime. Once the expression passes
Jayway's syntax check, the library's own parser takes over, translates the expression
into a QueryDSL `Predicate` (or a MongoDB `$elemMatch` for array-correlation patterns),
and the database executes the query natively. Only the **restricted subset** listed
below is accepted by the library's parser — anything not listed here returns
`400 Bad Request`.

All examples below assume a JSON array of objects such as:

```json
[
  {
    "name": "Fiber 100Mbps",
    "status": "active",
    "price": 49,
    "category": "broadband",
    "externalReference": [
      {"name": "MARKET_ACCOUNT_ID", "id": "OPCO-ID-012"},
      {"name": "ORDER_REFERENCE",   "id": "OPCO-ORDER-012"}
    ]
  }
]
```

#### Simple field equality

```
$[?(@.status == 'active')]
$[?(@.status != 'active')]
$[?(@.status == "active")]
```

String literals accept both `'...'` and `"..."`.

#### Comparison operators

```
$[?(@.price > 10)]
$[?(@.price >= 10)]
$[?(@.price < 100)]
$[?(@.price <= 100)]
```

#### Unary negation `!@.field`

```
$[?(!@.optionalField)]
```

Matches rows where the named field has no value, by `isnull-semantics`. Translates to
`IS_NULL`, the same as `@.field == null`; `@.field != null` is `IS_NOT_NULL`. Under the default
`MISSING_ONLY` that means the field is absent (a stored JSON `null` is a value); under `NULLISH`
a JSON `null` counts as no value too. See
[null-check widening](#null-check-widening-missing_only-vs-nullish). The same holds on all three
backends. Negation of array-match subforms, such as `!@.externalReference[?(...)]`, is refused
with a 400.

#### Logical AND / OR

```
$[?(@.status == 'active' && @.name == 'Fiber 100Mbps')]
$[?(@.status == 'active' || @.status == 'suspended')]
$[?((@.status == 'active' || @.status == 'suspended') && @.category == 'broadband')]
```

Parentheses control grouping. Arbitrary nesting depth is supported.

#### Nested field access

```
$[?(@.externalReference.name == 'ORDER_REFERENCE')]
```

Subject to allowlist and nested-path configuration
(`allow-nested-paths-jpa`, `allow-nested-paths-docdb`).

#### Sub-array correlation shorthand (`<arrayPath>[?(...)]`)

Compact form for *"filter docs where some element of `<arrayPath>` satisfies the
predicate."* All three forms below produce the same QueryDSL predicate and (on Mongo)
the same `$elemMatch` query:

```http
# Canonical wrapper form
GET /api/products?filter=$[?(@.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')])]

# Sub-array shorthand — `$.` prefix optional per TMF-630
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')]
GET /api/products?filter=prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')]
```

The shorthand is parsed by `JsonPathFilterPredicateBuilder.trySubArrayShorthand` and
rewritten to the canonical correlated form internally. The wrapper form is wordier but
unambiguous when a single filter expression combines multiple sub-array conditions
under `&&` / `||`.

**Trailing projection suffix is tolerated and discarded (2.1.3).** DPC-style consumers
build `?filter=` URLs by reusing their `?sort=` templates, which leaves a trailing
projection like `.productSpecCharacteristicValue[*].value` after the filter's `[?(...)]`.
The projection has no effect on the matched row set — that's fully determined by the
predicate — so the parser strips it:

```http
# All five forms produce the same filter (`prodSpecCharValueUse[?(@.id == 'X')]`)
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')]
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')].value
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')].productSpecCharacteristicValue.value
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == 'RC_OFFER_TYPE')].productSpecCharacteristicValue[*].value
GET /api/products?filter=$.prodSpecCharValueUse[?(@.id == "RC_OFFER_TYPE")].productSpecCharacteristicValue[*].value
```

A suffix that contains another `[?(...)]` predicate, a positional index access
(`[0]`), or a slice (`[0:5]`) is **rejected** with the standard "must be a filter
expression" 400.

#### What this library does NOT support (400)

- `IN` / `NIN` (use attribute-level `.in` / `.nin` operators instead)
- `SIZE`, `EMPTY`, `CONTAINS` (Jayway-specific — use `length()==N` for empty checks,
  array-match for containment)
- Bare exists check (`$[?(@.field)]`)
- Recursive descent operator (`..`)
- Functions other than `length()` (e.g. `count()`, `min()`, `max()`)
- `length()` outside the `== N` on collection-field scope
- Script expressions

On JSONB, PostgreSQL's own jsonpath is accepted besides (see section 3, "What `filter=` does NOT
support").

### Mongo `filter=` support scope

Supported subset (Mongo/document backends):

- wrapper form: `$[?(...)]` (canonical), `[?(...)]` (bare wrapper, TMF-630 shorthand),
  or `<arrayPath>[?(...)]` / `$.<arrayPath>[?(...)]` (sub-array correlation shorthand,
  rewritten to the canonical correlated form)
- logical operators: `&&`, `||`
- grouping with parentheses
- comparisons: `==`, `!=`, `>`, `>=`, `<`, `<=`
- regex match: `=~` with a `/pattern/` or `/pattern/i` literal; requires
  `regex.enabled=true` and honours `regex.max-length`, exactly like the attribute-side
  `.regex` / `.regexi` operators (on JSONB only under
  `opentmf.tmf630.jsonb.apply-regex-max-length=true`). Only the `i` flag is supported — other flags are
  rejected. On JPA roots the pattern is rendered as an escaped SQL `LIKE` for the
  LIKE-expressible subset (literals, `\`-escapes, `.`, `.*`, `.*?`, `^…$` anchors, `i`)
  and rejected with `400` outside it (3.4.0).
- literals: string (single- or double-quoted), number, boolean, `null`
- field paths: `@.field`, `@.nested.field`
- array correlation: `@.arrayField[?(...)]` with strict same-element semantics via
  `$elemMatch`
- positional index `[N]` in field paths — dotted numeric hop resolved natively by Mongo
  (2.1.5)
- `length() == N` on collection fields via the standard `$size` fast path (2.1.5)
- JSONPath wildcard `[*]` is accepted as a transparent projection sigil (stripped at
  parse time)
- trailing projection suffix on the sub-array shorthand is tolerated and discarded (see
  above)
- merge with attribute filtering in the same request — default `AND`, per-request
  override via `filter.combineWithAttributes=OR`

Not supported yet:

- full JSONPath language / functions (only restricted subset above)
- nested array filters inside array filters in a single expression
- broader wildcard / function / script-style JSONPath constructs

The supported subset is intended for production use; behaviour is intentionally
constrained for predictable parsing and backend translation.

### JPA `filter=` support scope

Key capability: JPA clients can express complex grouped where-conditions using
`filter=` with parentheses, `&&`, and `||` for non-array-correlation scenarios.

Supported subset (JPA backends):

- wrapper form: `$[?(...)]` (canonical), `[?(...)]` (bare wrapper), or
  `<arrayPath>[?(...)]` / `$.<arrayPath>[?(...)]` (sub-array correlation shorthand)
- logical operators: `&&`, `||`
- grouping with parentheses
- comparisons: `==`, `!=`, `>`, `>=`, `<`, `<=`
- literals: string, number, boolean, `null`
- field paths: `@.field`, `@.nested.field` (subject to allowlist and nested-path
  configuration)
- `length() == N` on collection fields via standard JPQL `SIZE(coll)` (2.1.5)
- merge with attribute filtering — default `AND`, override via
  `filter.combineWithAttributes=OR`

Not supported on JPA:

- array-correlation patterns such as `@.arrayField[?(...)]`
- positional index `[N]` in field paths (Mongo-only per TMF-630 Part 6 dotted-numeric
  semantics; JPQL cannot express element-N indexing on a plain collection)

These are rejected with `400 Bad Request`.

### When `filter=` returns 400

The library throws a filtering exception (mapped to HTTP `400`) for unsupported or
invalid `filter=` usage, including:

- expression is not a filter wrapper (must be `$[?(...)]`)
- expression has invalid JSONPath syntax
- unsupported operators / tokens are used
- unsupported literal forms are used
- `null` is used with unsupported operators (e.g. `> null`)
- more than one `filter` parameter is sent
- `filter.combineWithAttributes` has invalid value (must be `AND` or `OR`) or appears
  multiple times
- unknown / disallowed field paths when `on-unknown-json-path-field=REJECT`
- nested path usage when nested paths are disabled
- array-correlation usage on JPA backends
- positional index `[N]` in filter paths on JPA backends
- `length()` used with any comparator other than `==`, or on a non-collection leaf
- `filter=` exceeds configured max length
- `filter=` expression nesting exceeds 32 levels (hardening cap against paren-bomb stack overflow — bounds both within-Parser recursion and across-Parser nested array-match)
- JSONPath filter feature is disabled by configuration

All these return the TMF `ErrorMessage` body — see
[section 9](#9-error-response-shapes).

### When sort / paging / fields parameters return 400

Since 2.1.5, sort/paging errors also return the TMF `ErrorMessage` body (via
`Tmf630PagingExceptionHandler`). The following inputs produce a `400`:

- **`sort=`**
  - `sort=<field>` where the field is not in `sort-allowlist` (when allowlist is
    non-empty) → *"Sort property is not allowed: `<field>`"*
  - `sort=parent.child` when `allow-nested-sort-properties=false` → *"Nested sort
    properties are not allowed: `parent.child`"*
  - `sort=<field>` on a handler that binds a filter root (`@QuerydslPredicate(root = X)` /
    `@Tmf630JsonbFilter(root = X)`) where `X` declares no such field (**3.2.0**) →
    *"Unknown sort property: `<field>`"*. Handlers without a filter root are not checked —
    see [Unknown sort keys](#unknown-sort-keys-320).
- **`offset=`**
  - Negative value → *"offset must be >= 0"*
  - Non-numeric value → *"offset must be numeric"*
- **`limit=`**
  - Zero or negative value → *"limit must be > 0"*
  - Non-numeric value → *"limit must be numeric"*

- **Any query parameter (3.3.0)** — a raw value longer than
  `opentmf.tmf630.query-limits.max-param-value-length` (default `2048`) →
  *"Query parameter `<name>` is N characters long; the limit is 2048."*; a raw query string
  longer than `max-query-string-length` (default `4096`) answers `414` instead. Both are
  rejected before the handler runs — see
  [Error response shapes](#9-error-response-shapes).
- **Any query parameter the handler does not declare (3.5.0, opt-in)**: under
  `undeclared-query-params.on-undeclared: REJECT`, a judged read refuses it with *"unknown
  query parameter `<name>` — GET `<route>` takes only …"*. This includes `page`/`size` on a
  `Pageable` read and `fields` on a read without `@Tmf630Response`. Since 3.5.1, a TMF-630
  list refuses bare `page`/`size` too (*"… is a TMF-630 list, which pages with offset and
  limit"*). See [handbook §17](#17-undeclared-query-parameters-350).

**`fields=`** errors — unknown field names in the request are silently skipped (per
TMF-630 Part 1 §4.3 convention). Reflection catastrophes inside `FieldSelectionUtil`
surface as `500` with the TMF error body via `Tmf630FieldSelectionExceptionHandler` —
see [Error response shapes](#9-error-response-shapes) for the split.

### Spring Data Mongo entity-mapping gotchas

If you hand-write or generate entity classes for a Mongo collection (typical for a
read-only "proxy" service that filters/sorts data written by a different application),
two Spring Data idiosyncrasies bite specifically when you start using nested-array
predicates in correlated sort or filter.

#### Gotcha 1: name-based id-property auto-promotion on nested classes

Spring Data Mongo's id-property detection runs on **every persistent entity, root or
nested**:

1. If a property is annotated `@Id` → it's the id, mapped to `_id`.
2. Otherwise, if a property is literally named `id` → **promote it to id**, also mapped
   to `_id`.

Rule 2 historically caused JSONPath / simple-rich predicates referencing `@.id == 'X'` /
`[id=X]` to silently fail to match nested objects, since the BSON field had been
renamed to `_id`. **As of 2.0.1, this is handled transparently by the toolkit** —
`MongoFieldResolver` consults your `MongoMappingContext` at translation time and
rewrites the user-facing path to whatever BSON name your entity declares. You can write
predicates against `id` regardless of whether the nested field has `@Field("id")` or
relies on the default auto-promotion.

The mitigations below remain useful as **awareness items** — they explain *why* the
resolver does what it does — but for typical Spring Data Mongo entities, no
consumer-side configuration is required.

##### Diagnose first — what does your writer actually store?

Before picking a mitigation, **inspect a real document.** The fix depends on which
stack wrote the data:

```javascript
// In mongo shell, against the actual collection:
db.productOffering.findOne({}, { _id: 0 })
```

Look at one nested object. Is the inner key called `id` or `_id`?

| Writer stack | Nested field stored as | Reader's job |
| --- | --- | --- |
| Spring Data Mongo (Java/Kotlin) | `_id` | Either alias `_id` ↔ `id` on read, or write JSONPath/simple-rich predicates against `_id` directly |
| Anything else (Node, Python, Go, raw shell, vendor binary) | `id` | Tell Spring Data Mongo NOT to auto-remap, so `@.id` stays `id` end to end |

You will not pick the right mitigation by guessing. Run the diagnostic.

##### Mitigation A: surgical `@Field("id")` (writer doesn't remap)

When the BSON keeps nested `id` as `id`, annotate every nested class's `id` field on
the reader so Spring Data does not auto-promote it to `_id`:

```java
public class ProductSpecificationRef {
  @Field("id") String id;     // reference, not an entity identity
  String version;
  String href;
  String name;
}
```

Pros: locality — the exception is visible at the field. No global behaviour change.
Cons: easy to forget when adding a new entity class. Audit on every new model.

##### Mitigation B: global "only `@Id` counts" override (writer doesn't remap)

If you'd rather rule out name-based auto-promotion entirely, replace the default
`MongoMappingContext` with one that only honours `@Id`:

```java
@Configuration
class MongoMappingConfig {

  @Bean
  MongoMappingContext mongoMappingContext() {
    return new MongoMappingContext() {
      @Override
      protected <T> BasicMongoPersistentEntity<T> createPersistentEntity(
          TypeInformation<T> typeInformation) {
        return new BasicMongoPersistentEntity<T>(typeInformation) {
          @Override
          protected MongoPersistentProperty
              returnPropertyIfBetterIdPropertyCandidateOrNull(
                  MongoPersistentProperty property) {
            return property.isAnnotationPresent(Id.class) ? property : null;
          }
        };
      }
    };
  }
}
```

Pros: one bean, fixes everything. New entities need nothing.
Cons: now you must be **explicit about the top-level `_id`** — every root entity's
identity property has to be `@Id`-annotated (or `@Field("_id")`). For composite-key
resources like TMF620 ProductOffering (where `id + version` is the composite identity),
this is actually a feature: a bare `id` field stays as `id` and the composite is
whatever you choose to make `@Id`-annotated.

##### Mitigation C: alias `_id` → `id` on read (writer does remap)

When the writer is also Spring Data Mongo and the BSON has `_id` on nested objects,
neither `@Field("id")` nor a mapping-context override will help — the field truly isn't
`id` in storage. The cleanest fix is a custom read-side converter that aliases nested
`_id` back to `id` for non-root entities. This keeps every JSONPath / simple-rich
predicate referencing `@.id` portable across writer stacks. Sketch:

```java
@ReadingConverter
class NestedIdAliasingConverter
    implements GenericConverter {

  @Override
  public Set<ConvertiblePair> getConvertibleTypes() {
    return Set.of(new ConvertiblePair(Document.class, Document.class));
  }

  @Override
  public Object convert(@Nullable Object source, TypeDescriptor srcType, TypeDescriptor tgtType) {
    Document doc = (Document) source;
    if (doc != null && doc.containsKey("_id") && !doc.containsKey("id")) {
      doc.put("id", doc.remove("_id"));
    }
    return doc;
  }
}
```

Wire it into `MongoCustomConversions` and the `MappingMongoConverter`. The exact
registration depends on your read-path needs (you may want to scope this to nested-only,
leaving root `_id` intact). Treat the snippet as a starting point and verify with an
integration test against real data.

##### Mitigation D: bake `@Field("id")` into your code generator

If you generate models with `openapi-generator-maven-plugin`, the post-generation step
should add `@Field("id")` to every property named `id` automatically. A small Mustache
template override in `src/main/resources/openapi/templates/pojo.mustache` is enough —
flag the generator with a `vendorExtensions.x-is-id-field` rule and emit the annotation
conditionally. One-time template work, every nested id annotated forever.

#### Gotcha 2: the `_class` discriminator field

Spring Data writes the FQN of the Java class to `_class` by default. For a read-only
proxy that reads documents written by a different service, you can decouple from the
writer's package layout by overriding the `MappingMongoConverter`'s type mapper:

```java
@Bean
MappingMongoConverter mappingMongoConverter(
    MongoDatabaseFactory factory,
    MongoMappingContext ctx,
    MongoCustomConversions conv) {
  MappingMongoConverter c =
      new MappingMongoConverter(new DefaultDbRefResolver(factory), ctx);
  c.setCustomConversions(conv);
  c.setTypeMapper(new DefaultMongoTypeMapper(null));   // null typeKey → ignore _class
  return c;
}
```

This sidesteps polymorphic-type FQN matching entirely; Spring Data falls back to the
call-site class for every read. Safe for read-only proxies that don't have polymorphic
field types keyed on `_class`.

### TMF-630 compliance summary

The toolkit's stated scope is **the TMF-630 query contract**: attribute filtering,
JSONPath `filter=` / `fields=`, sorting, offset/limit paging with 200/206/416
semantics, and the shared error/exception mapping around those. Everything else in
TMF-630 (CRUD/PATCH, task resources, monitor pattern, notifications, event management,
JSON-Patch, JSON-LD hypermedia, JSON schemas) is intentionally left to the host
application.

The full section-by-section audit is in
[`docs/TMF630_COMPLIANCE_AUDIT.md`](./docs/TMF630_COMPLIANCE_AUDIT.md). Summary:

| Spec area                                              | Status                                                                                                                                                        |
| ------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Part 1 §3.3 status codes emitted by toolkit             | ✓ Yes — `200`, `206`, `400`, `416` (host app owns the rest)                                                                                                        |
| Part 1 §3.4 error body shape (`code`, `reason`, `message`, optional fields) | ✓ Yes — uniform across filter / sort / paging / range handlers (2.1.5)                                                                                              |
| Part 1 §4.3 `fields=` partial representation           | ✓ Yes — including `fields=none`, always-include `id`/`href`                                                                                                          |
| Part 1 §4.4 attribute filtering (`.gt=`, `.eq=`, etc.) | ✓ Yes — 26 operators, both suffix and URL-encoded literal forms                                                                                                    |
| Part 1 §4.5 pagination (`offset`, `limit`, `X-Total-Count`, `206`) | ✓ Yes — including `Link` header for navigation (2.1.5) and `416` for out-of-range offsets                                                                          |
| Part 1 §4.7 sorting                                    | ✓ Yes — `+`/`-` direction, comma-separated multi-field, dotted nested paths                                                                                        |
| Part 6 JSONPath `filter=`                              | ✓ Yes — restricted subset; see [Mongo](#mongo-filter-support-scope) / [JPA](#jpa-filter-support-scope) support scope. Includes `length()==N` and `[N]` (2.1.5). |
| Part 6 JSONPath `sort=`                                | ✓ Yes — end-to-end, both plain-find and correlated-sort executor paths                                                                                             |
| Part 1 §5 modify / §6 create / §7 delete / §8 task / §9 monitor / §10 notifications / §11 versioning / §12 event | — N/A — CRUD, workflow, and event patterns sit outside a query toolkit's architecture; application-level                                                        |
| Part 2 polymorphism / extension / EntityRefOrValue     | ↗ via [`opentmf/opentmf-v4-models`](https://github.com/opentmf/opentmf-v4-models) or [`opentmf/dnext-v4-models`](https://github.com/opentmf/dnext-v4-models) — Jackson 3 subtypes registered per module via `registerExtensions(JsonMapper.Builder)` |
| Part 2 depth / expand — query-time nested-resource expansion | — N/A — the toolkit's `fields=` selector covers the shallow-vs-deep story on its own axis; the two param names are reserved so they aren't misread as attribute filters |
| Part 3 hypermedia / JSON-LD                            | — N/A — response-representation concern, orthogonal to query                                                                                                     |
| Part 4 §1 Export/Import Task                           | — N/A — bulk transfer / job orchestration; application-level                                                                                                     |
| Part 4 §2 Entity Versioning (URL grammar + latest-version resolver) | ✓ Yes — shipped as of v3.0.0; see [top matrix row 16](#capability-matrix-by-backend)                                                                                |
| Part 4 §2.6 RBAC                                       | ↗ via [`opentmf/openid-rbac-security`](https://github.com/opentmf/openid-rbac-security) — declarative `application.yml` role gates                                 |
| Part 5 JSON Patch Query                                | ↗ via [`opentmf/opentmf-json-patch`](https://github.com/opentmf/opentmf-json-patch) — RFC 6902 (JSON Patch) + RFC 7396 (JSON Merge Patch) on Jackson 3             |
| Part 7 JSON Schemas                                    | — N/A — modelling patterns; delivered by the v4-models libraries above                                                                                            |

## POC databases used

The current proof-of-concept and integration coverage has been verified with these
databases:

- PostgreSQL `18.1-alpine` (via Testcontainers `jdbc:tc:postgresql:18.1-alpine:///db`)
  for JPA/SQL predicate and SQL reflection tests
- H2 (in-memory) for lightweight JPA-based integration scenarios
- MongoDB `8.0.5` (via Testcontainers `mongo:8.0.5`) for document-oriented filtering,
  including JSONPath array-correlation behaviour
- MariaDB `11.4.4` (via Testcontainers profile `it-mariadb`) for SQL/JPA compatibility
  validation
- Microsoft SQL Server `2022-CU14-ubuntu-22.04` (via Testcontainers profile `it-mssql`)
  for SQL/JPA compatibility validation
- Oracle XE `21-slim-faststart` (via Testcontainers profile `it-oracle`) for dedicated
  SQL/JPA validation
- IBM DB2 `11.5.0.0a` (via Testcontainers profile `it-db2`) for dedicated SQL/JPA
  validation

Notes:

- JSONPath array-correlation in `filter=` is supported for Mongo/document backends.
- The same array-correlation pattern is intentionally rejected for JPA backends (HTTP
  `400`).
- MariaDB coverage is used as a practical compatibility indicator for the MySQL family
  due to shared lineage and behaviour.
- Microsoft SQL Server coverage is used as a practical compatibility indicator for
  Sybase-family behaviour due to shared historical lineage.

## Build

```bash
mvn clean install
```

`install` (rather than `verify`) is recommended because the toolkit is a multi-module
project and the modules depend on each other transitively in the local Maven
repository. `install` writes the built `-SNAPSHOT` artifacts to `~/.m2/repository`,
making them resolvable from downstream projects on the same machine. `verify` runs all
tests and integration tests but stops before installation, so a downstream project
building against the current `-SNAPSHOT` would not find the artifacts.

**Snapshot normalization is off** for every build of this repository: `.mvn/maven.config`
carries `-Daether.artifactResolver.snapshotNormalization=false` (Maven 3.9.x, the enforcer's
range). With it, a resolved timestamped snapshot stays its own file instead of being copied over
the shared `<artifactId>-<base>-SNAPSHOT.jar`, which a second build on the same machine would
rewrite under this one's running JVM. The enforcer stops every build at `validate` when the line
is missing or overridden on the command line.

### JSONB combination suite

`Tmf630JsonbCombinationIT` (module `tmf630-toolkit-jsonb`) is a generated suite of the JSONB
filter, sort and count paths on a real PostgreSQL. Its axes:
- the declared type: String, the integer and decimal types, Boolean, LocalDate, OffsetDateTime,
  a plain and a `@JsonValue` enum, Object, Map, and lists of strings and of objects;
- the JSON value stored: the declared type, another type, unreadable text, JSON null, or the key
  absent;
- the operator;
- the entry, a URL operator or `filter=`;
- the position: top level, a nested object, inside an array, an array of arrays, a split
  collection;
- sorts in both directions on each field.

Each cell is judged against an oracle computed in Java from the seeded JSON, and checked to answer
rows or the toolkit's own 400, never a driver error. It runs twice:
- under the defaults;
- with every JSONB opt-in on (`Tmf630JsonbCombinationOptInsIT`).

Measured 2026-11-15 on PostgreSQL 18.1, with the cells counted as the suite reports them:

| run | cells | seconds for the cells | expected findings |
| --- | --- | --- | --- |
| defaults | 3,584 | 7.5 | 791 |
| opt-ins | 3,584 | 5.8 | 749 |

- The two classes take 23 s together, container start included, and the Maven call alone 27 s.
- 968 more combinations per run are skipped by a named rule, such as an operator that has no
  `filter=` form, or a sort order that is undefined.
- The expected findings, each with its reason, are listed in
  `src/test/resources/combination/expected-<mode>.tsv`: behaviour held for a ruling, kept by one,
  or the default of a switch.
- An unexpected finding fails the run. So does a listed finding that no longer fails as listed.
- Each run writes `target/combination/<mode>/findings.md`.

```bash
JAVA_HOME=/usr/lib64/openjdk-17 mvn -pl tmf630-toolkit-jsonb verify -Dtest=none \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test='Tmf630JsonbCombinationIT,Tmf630JsonbCombinationOptInsIT'
```

### Compatibility report against the released version

Backward compatibility is proven, not argued. `tmf630-toolkit-compat` (a test-only module, built
only under the `compat` profile, never deployed) asks the released version and the working tree
every request of the JSONB combination suite, the suite's cells on a Mongo twin, the typeable
cells on a JPA twin and the samples of the 3.6.0 compatibility ledger. It records each answer
(status and rows) and compares them:

```bash
JAVA_HOME=/usr/lib64/openjdk-17 tmf630-toolkit-compat/run.sh   # COMPAT_RELEASE=3.5.2 by default
```

Every Maven call of the script uses a private local repository, `target/compat-m2` unless
`COMPAT_LOCAL_REPO` names another, with the shared `~/.m2/repository` as its read-only tail. The
working tree's candidate is installed there and never into the shared repository, where another
build on the machine that resolves the same `-SNAPSHOT` coordinates could replace it between two
runs, and the report would compare the wrong jar. A gate that runs the script names its own
`COMPAT_LOCAL_REPO`.

Run R0 is the release and R1 the candidate under its defaults; R2 to R5 turn the JSONB opt-ins
on. The gate compares R0 with R1. A request that answered 200 must answer the same rows, and one
that answered a 4xx or a 5xx the same status. Every difference must be a fix named in
`tmf630-toolkit-compat/src/test/resources/compat/named-differences.tsv`, with its evidence where
the rule asks for it: the oracle's rows, or 3.5.2's rows for the same request with an enum named
by its constant. A named fix that no request exercises fails too, and so does a rule that lets a
request that answered 200 answer a 4xx or a 5xx.

`target/compat/report.md` starts with what the report does not cover, then lists every verdict
and what each switch changes. Each run starts PostgreSQL and Mongo containers.

### Local Sonar analysis (opt-in)

An opt-in `sonar` Maven profile runs the SonarScanner against a locally-running
SonarQube and blocks the build on Quality Gate failure. Authentication is not baked
into the pom — pass a token via env var or CLI:

```bash
# Against local SonarQube (http://localhost:9000) — the profile default:
SONAR_TOKEN=<your-local-token> mvn -Psonar clean verify

# Against a non-default host:
mvn -Psonar -Dsonar.host.url=https://sonar.example -Dsonar.token=<token> clean verify
```

The scanner binds to the `verify` phase in every module; the plugin's own
reactor-detection defers the actual scan to fire exactly once at the end of the
build (watch for `Delaying SonarQube Scanner to the end of multi-module project`
in the log — that's the deferral confirmation). `sonar.qualitygate.wait=true`
blocks the build until Sonar returns the Quality Gate verdict; a red gate fails
the build. Without `-Psonar`, no Sonar plugin is activated and the build behaves
exactly as before.

## License

Apache License 2.0.
