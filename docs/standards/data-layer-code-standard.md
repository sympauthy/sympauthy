---
description: The entity and the repository, what each may hold, and the per-dialect
  implementations every repository needs.
paths:
  - "server/src/main/kotlin/com/sympauthy/data/**"
---

# The `data` layer code standard

One of the [code standards](general-code-standard.md). This one covers the components the
`data` layer contributes: the entity and the repository. The shape of the table underneath them is
[the database standard](database-standard.md).

## Where a table goes

**A table's entity, its repository and each dialect's implementation sit together, in a package of
`data` named for the concept owning the table** — `data.user`, `data.lock`, [named as the general
standard has it](general-code-standard.md#where-a-package-goes). A column added to a table touches
all of them, so a reader opens one folder.

**A table an interactive flow session's type or step owns sits in the package named for its
owner** — `data.flow.step.confirm`, as `business.flow` names the step. The session's own table sits
in `data.flow` itself, and a part several steps share in `data.flow.<part>`.

**What wires a dialect is `platform.database`'s, not `data`'s**: the condition selecting it, its
datasource factory, its migration support and the connection's monitoring, as [the general
standard](general-code-standard.md#where-a-package-goes) has it. A dialect's implementation of a
repository is chosen by the annotation and the condition it carries, never by its package.

**What more than one table shares sits at the root of `data`**, as `SessionScoped` does.

## The entity

**An entity is a typed row that carries `@Serdeable` and names its table with
`@MappedEntity`.**

**The identifier is nullable, `var`, declared in the body, and carries `@Id` and
`@GeneratedValue`.** The constructor then lists the columns a caller must decide:

```kotlin
class …Entity(val …: UUID) {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
```

**That nullability stops at the layer boundary.** A business model's identifier is non-null, and the
[mapper](business-layer-code-standard.md) is where a row arriving without one fails.

**An entity mirrors the column, not the domain.** Store a closed set of values as a `String`, a list
as an `Array<String>`, a duration as the integer its column holds, and narrow them in the mapper.

**A timestamp is a domain value set by the manager that knows what it means.** The framework's
automatic created- and updated-at annotations stay off.

**A moment is a `LocalDateTime` in UTC, and a calendar date with no time of day is a `LocalDate`.**
The application forces the JVM's default zone to UTC at startup, which is what lets either one
round-trip through a zoneless column.

## The repository

**A repository declares queries and nothing else:**

```kotlin
interface …Repository : CoroutineCrudRepository<…Entity, UUID> {

    suspend fun findBy…(…): …Entity?
}
```

**Validation, authorization, transactions, defaulting and derived fields live above this layer.** A
rule written here is one no reader of the `business` layer can see.

**The entity and the repository of a table are named for the table**, in `PascalCase` and singular:
`interactive_flow_session_step_confirm` is `InteractiveFlowSessionStepConfirmEntity` and
`InteractiveFlowSessionStepConfirmRepository`, and each dialect's twin prefixes the dialect.

**A repository has an empty implementation per dialect, beside it.** Each extends the shared
interface and carries the dialect annotation and the condition that selects it from the configured
datasource.

**A derived update method is named for the column it sets.** Pass every further column as a
parameter and annotate the identifier, so the name never joins assignments with `And`.

**A delete returns the number of rows it removed**, as an `Int`.

## Queries the derived form cannot express

**A raw query is written in the intersection of every dialect.** One string is sent to all of
them, so keep every construct to what each of them understands.

**A statement no intersection can express is spelled once per dialect**, as an override carrying
that dialect's own query. An upsert is the case that arises, and it is worth a copy per dialect
only where a read-then-write would be a race the table's unique index would then refuse. Declare
the method on the shared interface, documented there, so every spelling answers one contract.

**A parameter whose type the driver cannot infer is given one.** An array bound into a raw query
carries an explicit type definition, and a value selected into a derived table is cast to its
column's type, since H2 types that source from the statement alone. An optional parameter keeps to
the one usage the driver types — `col = COALESCE(:value, col)` over a `NOT NULL` column, rather
than `:value IS NULL OR …`.

**A `json` column is written through a derived method, never through a raw query.** A map bound as a
raw-query parameter is stored as its `toString()` and fails on the next read; where a raw statement
is also needed, pair it with the derived write inside one transaction.

**A value of a closed set that a raw query writes or compares is a literal in the statement**,
spelled as the column stores it: the name of the enum the mapper narrows it to. Bind only what the
caller decides, so the signature never takes a status the method's name already states. The
repository test writes and asserts that value through the enum's `name`, so renaming a constant
fails there rather than leaving a statement that matches nothing.

**Anything raw is covered by a repository test against a real database of every dialect.** A green
run against one of them proves half the query. See [the testing standard](testing-standard.md).

**A criteria query is an extension function on the repository interface**, in the same file.

## What this standard does not cover

**Soft deletes.** A revoked row is a domain state with its own column, and nothing here filters rows
on the way out. The one column a query does filter on is the session id a sign-up's rows carry until
it completes — and that is not a soft delete either: the rows are not a past state being hidden,
they are a future one that has not happened yet, and only the queries that could hand one out name
it. [The provisional user](../design/provisional-user.md) is where that lives.

**Pagination in the repository.** Page and size arrive as ordinary parameters, and the defaults and
caps are [the collection standard's](collection-standard.md).

**Read replicas, sharding and any second datasource.** One logical database, one connection pool.

---

← [How the code is written](index.md)
