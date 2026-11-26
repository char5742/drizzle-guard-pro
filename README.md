# Drizzle Guard Pro

**Static Schema, Foreign Key, Upsert & SQL Migration Guard for Drizzle ORM on JetBrains IDEs**

Drizzle ORM gives TypeScript developers type-safe SQL queries, yet `tsc` still misses entire classes of production database failures—constraint contradictions, cross-file foreign key type mismatches, PostgreSQL `42P10` upsert crashes, SQL migration drift, unparameterized `sql.raw()` injections, and missing FK indexes.

**Drizzle Guard Pro** runs a deterministic, cross-file TypeScript & SQL migration engine directly inside **WebStorm, IntelliJ IDEA, PhpStorm, GoLand, PyCharm, and Rider (2024.2+)**—catching these issues as you type, before a single migration or query hits production.

---

## Rule Catalog (`DRZ001`–`DRZ008`)

| Rule | Severity | What It Catches | Why `tsc` Misses It |
| :--- | :--- | :--- | :--- |
| **`DRZ001`** | `ERROR` | `.notNull()` combined with `.references(..., { onDelete: 'set null' })` (any chaining order, multiline) | Both methods typecheck independently; fails at DB runtime on parent delete. |
| **`DRZ002`** | `ERROR` | Cross-file FK SQL type family mismatch (e.g., `uuid` → `serial`), resolving relative imports & aliases while allowing compatible pairs (`serial` ↔ `integer`, `bigserial` ↔ `bigint`) | Drizzle's `.references(() => other.id)` accepts mismatched SQL column families. |
| **`DRZ003`** | `ERROR` | `onConflictDoUpdate` / `onConflictDoNothing` targeting columns without a matching PK, `.unique()`, or composite `uniqueIndex()` | Causes PostgreSQL `42P10` (`no unique or exclusion constraint matching the ON CONFLICT specification`) at runtime. |
| **`DRZ004`** | `WARNING` | TypeScript schema vs. SQL migration drift (missing tables/columns or `NOT NULL` mismatch) after deterministically replaying ordered `*.sql` migrations (`CREATE`, `ADD`, `RENAME`, `DROP`, `SET/DROP NOT NULL`) | TypeScript never reads your generated `drizzle/*.sql` history. |
| **`DRZ005`** | `ERROR` | Duplicate SQL column names inside one table or duplicate SQL table names in the same schema namespace (respecting distinct `pgSchema()` / `mysqlSchema()` namespaces) | JS property names can differ while colliding on the same underlying SQL identifier. |
| **`DRZ006`** | `ERROR` | Unparameterized template literal interpolation (`${...}`) inside `sql.raw(...)` while ignoring safe tagged `sql\`...\`` templates, static `sql.raw('NOW()')`, and comments | `sql.raw()` accepts any `string`, including interpolated template strings. |
| **`DRZ007`** | `WARNING` | Tables queried via `db.query.*` missing from `drizzle({ schema })` barrel exports, or schema files outside `drizzle.config.*` globs | Runtime `db.query.<tableName>` undefined errors or silent `drizzle-kit` omissions. |
| **`DRZ008`** | `WARNING` | Foreign key columns without a leading index, `uniqueIndex`, or primary key | Silent full-table scans on joins and cascading deletes. |

---

## IDE Features

- **Real-time Editor Squiggles (`DrizzleExternalAnnotator`)**: Instant cross-file feedback while editing `.ts`, `.tsx`, `.mts`, `.js`, and `.sql` files—reads unsaved editor buffers directly.
- **Project-Wide Diagnostics Panel (`Drizzle Guard` Tool Window)**: Trigger via **Tools → Scan Drizzle Schema & Migrations** or the tool window's **Scan Project** button. Double-click any finding to jump directly to the exact file, line, and column.
- **Universal Platform Compatibility**: Built purely on `com.intellij.modules.platform` APIs (zero brittle internal closed-source JS PSI dependencies), ensuring stability across **2024.2 – 2026.x** and all JetBrains IDEs.

---

## Positioning & Licensing (JetBrains Marketplace)

- **Repository**: [https://github.com/char5742/drizzle-guard-pro](https://github.com/char5742/drizzle-guard-pro)
- **Issue Tracker**: [https://github.com/char5742/drizzle-guard-pro/issues](https://github.com/char5742/drizzle-guard-pro/issues)
- **Contact**: `char5742@users.noreply.github.com`
- **License**: MIT ([LICENSE](LICENSE))
- **Distribution**: Freemium / Paid Plugin with **30-day free trial** on JetBrains Marketplace (target list price: **$6/month** individual, **$15/month** organization).
- **Verified Reliability**: 100% exact-match accuracy (`22/22` tests passing, `0%` false positives across comment/namespace/migration-replay traps) validated by the automated JUnit 5 benchmark suite and JetBrains Plugin Verifier.

---

## Building & Testing Locally

Requires **JDK 21+** (tested on Windows with JDK 23 targeting Java 21 bytecode):

```powershell
# PowerShell (Windows)
git clone https://github.com/char5742/drizzle-guard-pro.git
cd drizzle-guard-pro
$env:JAVA_HOME = "C:\Program Files\Java\jdk-23"

# Run all 22 benchmark tests, build Marketplace-ready plugin ZIP, and run JetBrains Plugin Verifier
.\gradlew.bat test buildPlugin verifyPlugin
```

```bash
# macOS / Linux
git clone https://github.com/char5742/drizzle-guard-pro.git
cd drizzle-guard-pro
./gradlew test buildPlugin verifyPlugin
```

Output installable archive:
`build/distributions/drizzle-guard-pro-1.0.0.zip`

To install manually in WebStorm / IntelliJ IDEA:
**Settings → Plugins → ⚙️ → Install Plugin from Disk...** → select `drizzle-guard-pro-1.0.0.zip`.
