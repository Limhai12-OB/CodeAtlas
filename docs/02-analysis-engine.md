# 02 — Java Analysis Engine & Graph Data Model

> Status: **Implemented through M3** (inventory, parse, declare, resolve); Spring detection (§4) and insights are M6/M7.

## 1. Contract

```java
public interface LanguageAnalyzer {               // SPI: one per language
    String language();                            // "java"
    boolean supports(ProjectInventory inv);
    LanguageAnalysis analyze(ProjectInventory inv, AnalysisContext ctx);
}

public interface FrameworkDetector {               // SPI: Spring now; Micronaut/Quarkus/JAX-RS later
    String framework();                           // "spring"
    void enrich(GraphBuilder graph, SymbolTable symbols, AnalysisContext ctx);
}

public final class AnalysisEngine {
    AnalysisResult run(Path root, EngineConfig cfg, ProgressListener p, CancellationToken c);
}
```

`AnalysisResult` is an immutable value object: `nodes`, `edges`, `diagnostics` (unresolved and partial items), `issues`, `metrics`, `projectStructure`, `sourceFiles` (path, hash, language, size, line count) and `engineVersion`. It knows nothing about the DB, Spring or HTTP.

## 2. Pipeline

| # | Stage | What happens | Output |
|---|---|---|---|
| 1 | **Inventory** | Walk the tree. Apply exclusions (`target/`, `build/`, `out/`, `.gradle/`, `node_modules/`, `.git/`, `.idea/`, generated sources, binaries) and honour `.gitignore`. Skip files over the size cap | `ProjectInventory` |
| 2 | **Structure** | Detect `pom.xml` / `build.gradle(.kts)` / `settings.gradle`. Derive **modules** (Maven `<modules>`, Gradle `include`), **source roots** (`src/main/java`, `src/test/java`, plus custom roots by scanning `package` declarations), and declared dependencies. Build files are *parsed as text/XML*, never executed | `ProjectStructure` |
| 3 | **Parse** | Parallel JavaParser parse (bounded pool, per-file timeout). Parse errors are recorded as diagnostics; partial ASTs are still used | `CompilationUnit`s |
| 4 | **Declare** | Pass 1: collect every type, method, constructor and field with its FQN, signature, modifiers, annotations, Javadoc summary and source range into a `SymbolTable` | symbol table |
| 5 | **Resolve** | Pass 2: resolve type references, extends/implements, field types, parameter types, and method calls. Uses JavaSymbolSolver with `ReflectionTypeSolver` (JDK only) + `JavaParserTypeSolver` per source root. The **project classpath is never resolved** (that would mean running builds), so library types fall back to import-based resolution | typed edges with confidence |
| 6 | **Frameworks** | `SpringDetector`: stereotypes, beans, injection points, request mappings → endpoints, JPA entities and associations | roles, endpoint nodes, INJECTS / EXPOSES / MAPS_TO edges |
| 7 | **Graph** | Containment hierarchy, external-library collapse, roll-up edges at package and module level | final node/edge sets |
| 8 | **Insights** | Cycle detection (Tarjan SCC) at package and class level, fan-in/fan-out, instability, layer-rule checks, oversized classes | `issues`, `metrics` |
| 9 | **Chunks** | Split sources into retrieval chunks aligned to symbols (method/class bodies, max ~1.5k tokens, with header context) | `chunks` (embedded later by `assistant`) |

Cancellation is checked between files in stages 3–5 and between stages.

## 3. Resolution strategy & honesty about limits

Each edge carries **evidence** and a **resolution** level, so the UI and the AI can say how sure we are:

| `resolution` | Meaning | Example |
|---|---|---|
| `RESOLVED` | Symbol solver resolved the target to a declaration in this repo or the JDK | `orderService.place(cmd)` → `OrderService#place(PlaceOrderCmd)` |
| `INFERRED` | Resolved by deterministic heuristic (explicit import, same package, unique simple name) without full type resolution | call on a field whose type is imported but whose generic bound is unknown |
| `EXTERNAL` | Target is outside the repo (library): one `EXTERNAL` node per library type. `java.*` targets are counted only, never edges (decision #28) | `JpaRepository`, `RestTemplate` |
| `UNRESOLVED` | Not resolvable statically (reflection, lambdas into unknown APIs, missing sources) | stored as a diagnostic, **not** as an edge |

**How calls are resolved (M3, decisions #26–27):**
1. JavaSymbolSolver resolves the call exactly. It reads repository types from our already-parsed ASTs and JDK types by reflection → `RESOLVED` (overloads included).
2. Otherwise the receiver type is inferred from declarations: locals, parameters, fields (incl. inherited), `this`/`super`, casts, `new`, the return type of a previously resolved call, static imports. The method is then matched by name and arity in the repository hierarchy → `INFERRED` (to the method, or to the type for overloads, record/Lombok accessors and library-inherited methods).
3. Receiver is a library type → `EXTERNAL` edge. Receiver unknown but provably library (library call chain, untyped variable or library static wildcard, **and** no repository member with that name and arity) → counted external, no edge.
4. Anything else → `UNRESOLVED_CALL` diagnostic.

Known blind spots, reported in every snapshot's limitations section:
- Calls through interfaces resolve to the interface method. Implementations are linked via `IMPLEMENTS`, and dispatch is not guessed.
- Reflection, dynamic proxies, AOP, `ApplicationContext.getBean`, and conditional beans (`@ConditionalOn…`, `@Profile`) are not modelled. Conditionals are recorded as metadata.
- Lombok-generated members are invisible to the AST. We detect Lombok annotations (`@RequiredArgsConstructor`, `@Getter`, `@Data`…) and synthesise *only* constructor-injection edges from `final` fields when `@RequiredArgsConstructor`/`@AllArgsConstructor` is present, marked `INFERRED`.
- Library generics (e.g. `JpaRepository<Order, Long>`) are read from the declaration's type arguments, not resolved from library jars.

## 4. Spring detection rules (implemented in M6, stage `FRAMEWORKS`)

The detector (`SpringDetector`) runs after resolution on the evidence-backed graph, so every result it adds rests on references the resolver already established. Annotations are matched by qualified name, or by simple name when the annotation's import could not be resolved.

| Pattern | Result |
|---|---|
| `@RestController`, `@Controller` | role `CONTROLLER`, layer `web` (`restController=true` for `@RestController`) |
| `@ControllerAdvice`, `@RestControllerAdvice` | role `CONTROLLER_ADVICE`, layer `web` |
| `@Service` | role `SERVICE`, layer `service` |
| `@Repository`, or an interface extending (transitively) an `org.springframework.data.*Repository` | role `REPOSITORY`, layer `persistence` |
| `@Component` / `@Configuration` / `@SpringBootApplication` | roles `COMPONENT` / `CONFIGURATION` / `APPLICATION` |
| Custom stereotype: an annotation type annotated with one of the above | the same role as its meta-annotation (one level) |
| `@Entity`, `@Embeddable`, `@MappedSuperclass` (jakarta or javax) | roles `ENTITY`, `EMBEDDABLE`, `MAPPED_SUPERCLASS`, layer `domain` |
| `@Autowired`/`@Inject`/`@Resource` field or method; the single or `@Autowired` constructor; `@Bean` method parameters | `INJECTS` from the bean type to each declared parameter/field type, evidence = the parameter/field, `via` = member (`constructor` for constructors) |
| Lombok `@RequiredArgsConstructor` (final, non-static fields) / `@AllArgsConstructor`, no explicit constructor | `INJECTS`, resolution `INFERRED` (the constructor is generated, not in the source) |
| `@Bean` method | attribute `bean=true` |
| class `@RequestMapping` × method `@Get/Post/Put/Delete/PatchMapping` or `@RequestMapping(method=…)` | `ENDPOINT` node per (HTTP method, path), key `endpoint:GET /path`; `EXPOSES` handler → endpoint. Paths are evaluated from literals, `+` concatenation, arrays and `static final String` constants (own type, enclosing types, supertypes, interface constants). Anything else is kept as written, `{?expr}`, with a `DYNAMIC_PATH` diagnostic. `RequestMapping` without `method` is `ANY`. "/x" and "/x/" are one endpoint |
| The same (method, path) mapped twice | first handler (sorted by type key) keeps it; `DUPLICATE_ENDPOINT` diagnostic for the other |
| `@Table(name)` / no `@Table` | `TABLE` node, `MAPS_TO` entity → table; without `@Table` the name is Spring Boot's snake_case default of `@Entity(name)` or the class name, resolution `INFERRED` |
| `@OneToOne/@OneToMany/@ManyToOne/@ManyToMany` on a field whose type (or type argument) is an entity | `ASSOCIATES` entity → entity with `association` ("pets: ONE_TO_MANY (mappedBy=…, cascade=…)") |
| Method and constructor parameters | stored on the node with annotations (`@PathVariable`, `@RequestParam`, `@RequestBody`, …) |

Not modelled: conditional beans (`@Conditional*`, `@Profile`), component-scan boundaries, AOP, beans registered at runtime, injection of JDK types (JDK targets are counted, never edges, §3), collection injection (`List<Plugin>` injects `List`, not each `Plugin`), functional routes (`RouterFunction`), meta-annotations deeper than one level.

Request flows (API Explorer) are computed at query time on the cached graph (decision #43), not stored.

## 5. Graph data model

### Node kinds
`MODULE`, `PACKAGE`, `FILE`, `CLASS`, `INTERFACE`, `ENUM`, `RECORD`, `ANNOTATION`, `METHOD`, `CONSTRUCTOR`, `FIELD`, `ENDPOINT`, `TABLE`, `EXTERNAL`.

Spring concepts (controller, service, …) are **roles on a type node**, not separate kinds. A class can be both `@Service` and `@Transactional`, and keeping kind and role orthogonal keeps filters simple (`kind=CLASS AND role=SERVICE`). The UI presents roles as first-class filter chips, which satisfies the spec's "controllers/services/repositories/entities as node types".

### Node fields
| Field | Notes |
|---|---|
| `id` | DB surrogate (bigint), snapshot-scoped |
| `key` | **Stable, deterministic** identity across snapshots (decision #25): `type:com.acme.order.OrderService`, `method:com.acme.order.OrderService#place(com.acme.order.PlaceOrderCmd)`, `ctor:…#<init>(…)`, `field:…#name`, `package:com.acme.order@order-service`, `module:order-service`, `external:org.slf4j.Logger`, later `endpoint:POST /api/orders`. This makes future snapshot diffing and the "time machine" possible |
| `kind`, `name`, `fqn` | |
| `parentId` | Containment: module ▸ package ▸ type ▸ member. Nested types sit under their outer type |
| `role`, `layer` | Spring role and architectural layer (nullable) |
| `filePath`, `startLine`, `endLine` (+ cols) | Source range |
| `visibility`, `modifiers` | |
| `metadata` (jsonb) | annotations with attribute values, signature, return type, generic args, endpoint details, metrics (LOC, method count, fan-in/out) |

### Edge kinds
| Kind | From → To | Source of evidence |
|---|---|---|
| `CONTAINS` | parent → child | structural (stored implicitly via `parentId`, materialised only in API responses) |
| `IMPORTS` | file/type → type/package | `import` declaration |
| `EXTENDS` | type → type | `extends` |
| `IMPLEMENTS` | class → interface | `implements` |
| `CALLS` | method/ctor → method/ctor | method-call expression |
| `INJECTS` | type → type | Spring injection site |
| `REFERENCES` | type/member → type | field type, param/return type, generic arg, JPA association, `new X()` |
| `DEPENDS_ON` | package→package, module→module | **roll-up** of the above (derived) |
| `EXPOSES` | handler method → endpoint | mapping annotations |
| `MAPS_TO` | entity → table | `@Entity`/`@Table` |

Every non-derived edge stores **evidence**: `filePath`, `line`, `origin` (`import`, `field-type`, `ctor-param`, `method-call`, `annotation:@Autowired`, …), and `resolution`. Duplicate edges (same from, to, kind) are merged with an `occurrences` count, and the evidence list is capped at the first N sites, with a total count.

### Hierarchical projection ("visible set" aggregation)
The explorer never loads the whole graph. The client holds an **expanded set** (`E`). The visible nodes are the children of expanded nodes plus the roots. Every type-level edge `(a → b)` is projected onto `(visibleAncestor(a) → visibleAncestor(b))` and aggregated, giving a `count` and a breakdown by kind. Self-loops are dropped.

On the server, `SnapshotGraphCache` loads the snapshot's type-level graph (types and above, with no member edges) into compact in-memory arrays. That is roughly 10k nodes and 100k edges for a large monolith, about 10–30 MB. Each node gets precomputed ancestor chains, so a projection is O(edges). Member-level (method/field) edges are fetched from the DB only when the user expands a type. Snapshots are immutable, so the cache needs no invalidation, just LRU eviction.

## 6. Testing the engine

- **Fixture repos** in `backend/codeatlas-analysis-engine/src/test/resources/fixtures/` are small hand-written projects, each targeting one feature (`spring-basic`, `jpa-associations`, `lombok-injection`, `cycles`, `multi-module-maven`, `gradle-multi`, `parse-errors`, `generics-and-nested`).
- **Golden tests** serialise the `AnalysisResult` to sorted, normalised JSON and diff it against a committed snapshot. Any intended change updates the golden file in the same PR.
- **Acceptance corpus** (opt-in, not in unit CI): `spring-petclinic` and one larger OSS Spring app, run with recorded timings and memory as a performance baseline.
- **Property checks**: every edge endpoint exists, every node has a valid parent chain, every evidence line falls within its file's line count.
