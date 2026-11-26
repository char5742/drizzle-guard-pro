# Schema Guard for Drizzle ORM

**Static Schema, Foreign Key, Upsert & SQL Migration Guard for Drizzle ORM on JetBrains IDEs**

Drizzle ORM gives TypeScript developers type-safe SQL queries, yet `tsc` still misses entire classes of production database failures—constraint contradictions, cross-file foreign key type mismatches, PostgreSQL `42P10` upsert crashes, SQL migration drift, unparameterized `sql.raw()` injections, and missing FK indexes.

**Schema Guard for Drizzle ORM** runs a deterministic, 100% local, cross-file TypeScript & SQL migration engine directly inside **WebStorm, IntelliJ IDEA, PhpStorm, GoLand, PyCharm, and Rider (2024.2+)**—catching these issues as you type, before a single migration or query hits production.

---

## Rule Catalog (`DRZ001`–`DRZ008`)

| Rule | Severity | What It Catches | Why `tsc` Misses It |
| :--- | :--- | :--- | :--- |
| **`DRZ001`** | `ERROR` | `.notNull()` combined with `.references(..., { onDelete: 'set null' })` (any chaining order, multiline, including self-referential FKs) | Both methods typecheck independently; fails at DB runtime on parent delete. |
| **`DRZ002`** | `ERROR` | Cross-file FK SQL type family mismatch (e.g., `uuid` → `serial`), resolving relative imports, aliases, barrel re-exports, and `customType()` builders while allowing dialect-compatible pairs (PG `serial` ↔ `integer`, MySQL `serial` ↔ `bigint`, `bigserial` ↔ `bigint`) | Drizzle's `.references(() => other.id)` accepts mismatched SQL column families. |
| **`DRZ003`** | `ERROR` | `onConflictDoUpdate` / `onConflictDoNothing` targeting columns without a matching PK, composite `primaryKey()`, `.unique()`, `unique().on()`, or composite `uniqueIndex()` | Causes PostgreSQL `42P10` (`no unique or exclusion constraint matching the ON CONFLICT specification`) at runtime. |
| **`DRZ004`** | `WARNING` | TypeScript schema vs. SQL migration drift (missing tables/columns or `NOT NULL` mismatch) after deterministically replaying ordered `*.sql` migrations (`CREATE`, `ADD`, `RENAME`, `DROP`, `SET/DROP NOT NULL`, composite `PRIMARY KEY`) | TypeScript never reads your generated `drizzle/*.sql` history. |
| **`DRZ005`** | `ERROR` | Duplicate SQL column names inside one table or duplicate SQL table names in the same schema namespace (respecting distinct `pgSchema()` / `mysqlSchema()` namespaces) | JS property names can differ while colliding on the same underlying SQL identifier. |
| **`DRZ006`** | `ERROR` | Unparameterized template literal interpolation (`${...}`) inside `sql.raw(...)` while ignoring safe tagged `sql\`...\`` templates, static `sql.raw('NOW()')`, and comments | `sql.raw()` accepts any `string`, including interpolated template strings. |
| **`DRZ007`** | `WARNING` | Tables queried via `db.query.*` missing from `drizzle({ schema })` barrel exports (wildcard & named re-exports), or schema files outside `drizzle.config.*` globs/directories | Runtime `db.query.<tableName>` undefined errors or silent `drizzle-kit` omissions. |
| **`DRZ008`** | `WARNING` | Foreign key columns without a leading index, `uniqueIndex`, or primary key | Silent full-table scans on joins and cascading deletes. |

---

## IDE Features

- **Real-time Editor Squiggles**: Instant cross-file feedback while editing `.ts`, `.tsx`, `.mts`, `.js`, and `.sql` files—reads unsaved editor buffers directly.
- **Project-Wide Diagnostics Panel (`Drizzle Guard` Tool Window)**: Trigger via **Tools → Scan Drizzle Schema & Migrations** or the tool window's **Scan Project** button. Double-click any finding to jump directly to the exact file, line, and column.
- **Universal Platform Compatibility**: Built purely on standard IntelliJ Platform APIs for **WebStorm, IntelliJ IDEA, PhpStorm, GoLand, PyCharm, and Rider (2024.2+)**.
- **100% Local & Private**: Zero external network calls, zero telemetry, zero source code uploads.

---

## Installation & Licensing

Install directly from **JetBrains Marketplace** (`Settings / Preferences → Plugins → Marketplace → "Schema Guard for Drizzle ORM"`):

- **Free Trial**: Full 30-day free evaluation trial via JetBrains Marketplace.
- **Personal Subscription**: $5/month or $49/year (includes Perpetual Fallback License after 12 consecutive months).
- **Commercial (Organization) Subscription**: $12/user/month or $119/user/year.
- **Vendor**: `autotroph`
- **Issue Tracker & Support**: [https://github.com/char5742/drizzle-guard-pro/issues](https://github.com/char5742/drizzle-guard-pro/issues)
- **End User License Agreement (EULA)**: [EULA.md](EULA.md)
- **Privacy Policy**: [PRIVACY.md](PRIVACY.md)

---

*Disclaimer: Schema Guard for Drizzle ORM is an independent static analysis product by autotroph and is not affiliated with, endorsed by, or sponsored by Drizzle Team.*
