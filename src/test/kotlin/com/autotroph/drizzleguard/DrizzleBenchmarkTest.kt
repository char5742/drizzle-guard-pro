package com.autotroph.drizzleguard

import com.autotroph.drizzleguard.core.DrizzleAnalyzer
import com.autotroph.drizzleguard.core.RuleId
import com.autotroph.drizzleguard.core.SourceLexer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

class DrizzleBenchmarkTest {

    data class BenchmarkCase(
        val caseId: String,
        val title: String,
        val category: String,
        val expectedRules: Set<RuleId>,
        val files: Map<String, String>,
    )

    private fun buildCorpus(): List<BenchmarkCase> = listOf(
        // TC01: Multiline reversed chain .references(set null).notNull()
        BenchmarkCase(
            caseId = "TC01",
            title = "Multiline reversed chain .references(set null).notNull()",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ001_SET_NULL_ON_NOT_NULL),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, integer, text, index } from 'drizzle-orm/pg-core';

export const users = pgTable('users', {
  id: serial('id').primaryKey(),
  email: text('email').notNull().unique(),
});

export const posts = pgTable('posts', {
  id: serial('id').primaryKey(),
  authorId: integer('author_id')
    .references(() => users.id, {
      onDelete: 'set null',
      onUpdate: 'cascade',
    })
    .notNull(),
}, (t) => [
  index('posts_author_idx').on(t.authorId),
]);
""".trimIndent()
            ),
        ),
        // TC02: CLEAN TRAP: nullable FK with set null + commented out .notNull()
        BenchmarkCase(
            caseId = "TC02",
            title = "Clean trap: nullable FK set null with commented .notNull()",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, integer, index } from 'drizzle-orm/pg-core';

export const users = pgTable('users', {
  id: serial('id').primaryKey(),
});

export const comments = pgTable('comments', {
  id: serial('id').primaryKey(),
  // Previously .notNull() before soft-delete migration
  /* authorId: integer('author_id').notNull().references(() => users.id, { onDelete: 'set null' }) */
  authorId: integer('author_id').references(() => users.id, { onDelete: 'set null' }),
}, (t) => [
  index('comments_author_idx').on(t.authorId),
]);
""".trimIndent()
            ),
        ),
        // TC03: Cross-file FK type mismatch (uuid -> serial)
        BenchmarkCase(
            caseId = "TC03",
            title = "Cross-file FK type mismatch (uuid references serial)",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ002_FK_TYPE_MISMATCH),
            files = mapOf(
                "src/db/users.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const users = pgTable('users', {
  id: serial('id').primaryKey(),
  name: text('name').notNull(),
});
""".trimIndent(),
                "src/db/orders.ts" to """
import { pgTable, serial, uuid, index } from 'drizzle-orm/pg-core';
import { users } from './users';

export const orders = pgTable('orders', {
  id: serial('id').primaryKey(),
  userId: uuid('user_id').notNull().references(() => users.id),
}, (t) => [
  index('orders_user_idx').on(t.userId),
]);
""".trimIndent(),
            ),
        ),
        // TC04: CLEAN TRAP: Cross-file compatible serial<->integer & aliased import
        BenchmarkCase(
            caseId = "TC04",
            title = "Clean trap: compatible serial<->integer with aliased import",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/db/users.ts" to """
import { pgTable, serial, bigserial } from 'drizzle-orm/pg-core';
export const users = pgTable('users', {
  id: serial('id').primaryKey(),
  orgSeq: bigserial('org_seq', { mode: 'number' }).unique(),
});
""".trimIndent(),
                "src/db/orders.ts" to """
import { pgTable, serial, integer, bigint, index } from 'drizzle-orm/pg-core';
import { users as accounts } from './users';

export const orders = pgTable('orders', {
  id: serial('id').primaryKey(),
  accountId: integer('account_id').notNull().references(() => accounts.id),
  orgSeq: bigint('org_seq', { mode: 'number' }).references(() => accounts.orgSeq),
}, (t) => [
  index('orders_account_idx').on(t.accountId),
  index('orders_org_idx').on(t.orgSeq),
]);
""".trimIndent(),
            ),
        ),
        // TC05: onConflictDoUpdate targeting non-unique column
        BenchmarkCase(
            caseId = "TC05",
            title = "onConflictDoUpdate target lacks unique constraint (PG 42P10)",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ003_ON_CONFLICT_NON_UNIQUE),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const customers = pgTable('customers', {
  id: serial('id').primaryKey(),
  email: text('email').notNull(),
  plan: text('plan').notNull(),
});
""".trimIndent(),
                "src/services/upsert.ts" to """
import { customers } from '../db/schema';
export async function upsertCustomer(db: any, email: string, plan: string) {
  return db.insert(customers).values({ email, plan }).onConflictDoUpdate({
    target: customers.email,
    set: { plan },
  });
}
""".trimIndent(),
            ),
        ),
        // TC06: CLEAN TRAP: composite onConflictDoUpdate backed by composite uniqueIndex
        BenchmarkCase(
            caseId = "TC06",
            title = "Clean trap: composite onConflictDoUpdate backed by uniqueIndex",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, integer, text, uniqueIndex } from 'drizzle-orm/pg-core';
export const memberships = pgTable('memberships', {
  orgId: integer('org_id').notNull(),
  userId: integer('user_id').notNull(),
  role: text('role').notNull(),
}, (t) => [
  uniqueIndex('memberships_org_user_uq').on(t.orgId, t.userId),
]);
""".trimIndent(),
                "src/services/member.ts" to """
import { memberships } from '../db/schema';
export async function setRole(db: any, orgId: number, userId: number, role: string) {
  return db.insert(memberships).values({ orgId, userId, role }).onConflictDoUpdate({
    target: [memberships.orgId, memberships.userId],
    set: { role },
  });
}
""".trimIndent(),
            ),
        ),
        // TC07: Composite onConflictDoUpdate mismatching composite uniqueIndex columns
        BenchmarkCase(
            caseId = "TC07",
            title = "Composite onConflictDoUpdate mismatches uniqueIndex columns",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ003_ON_CONFLICT_NON_UNIQUE),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, integer, text, uniqueIndex } from 'drizzle-orm/pg-core';
export const memberships = pgTable('memberships', {
  orgId: integer('org_id').notNull(),
  userId: integer('user_id').notNull(),
  role: text('role').notNull(),
}, (t) => [
  uniqueIndex('memberships_org_user_uq').on(t.orgId, t.userId),
]);
""".trimIndent(),
                "src/services/member.ts" to """
import { memberships } from '../db/schema';
export async function upsertRole(db: any, orgId: number, userId: number, role: string) {
  return db.insert(memberships).values({ orgId, userId, role }).onConflictDoUpdate({
    target: [memberships.orgId, memberships.role],
    set: { userId },
  });
}
""".trimIndent(),
            ),
        ),
        // TC08: Schema vs Migration drift: added column missing from SQL migrations
        BenchmarkCase(
            caseId = "TC08",
            title = "Schema-vs-Migration drift: new column missing from drizzle/*.sql",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const subscriptions = pgTable('subscriptions', {
  id: serial('id').primaryKey(),
  plan: text('plan').notNull(),
  stripeCustomerId: text('stripe_customer_id').notNull(),
});
""".trimIndent(),
                "drizzle/0000_init.sql" to """
CREATE TABLE "subscriptions" (
  "id" serial PRIMARY KEY NOT NULL,
  "plan" text NOT NULL
);
""".trimIndent(),
            ),
        ),
        // TC09: CLEAN TRAP: Multi-step SQL migration replay (CREATE + RENAME + DROP) matches final schema
        BenchmarkCase(
            caseId = "TC09",
            title = "Clean trap: multi-step SQL migration replay (CREATE + RENAME + DROP)",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const profiles = pgTable('profiles', {
  id: serial('id').primaryKey(),
  contactEmail: text('contact_email').notNull(),
  bio: text('bio'),
});
""".trimIndent(),
                "drizzle/0000_init.sql" to """
CREATE TABLE "profiles" (
  "id" serial PRIMARY KEY NOT NULL,
  "email" text NOT NULL,
  "legacy_flag" boolean DEFAULT false
);
""".trimIndent(),
                "drizzle/0001_rename_and_add.sql" to """
ALTER TABLE "profiles" RENAME COLUMN "email" TO "contact_email";
ALTER TABLE "profiles" ADD COLUMN "bio" text;
""".trimIndent(),
                "drizzle/0002_drop_legacy.sql" to """
ALTER TABLE "profiles" DROP COLUMN "legacy_flag";
""".trimIndent(),
            ),
        ),
        // TC10: Migration nullability drift: schema has .notNull() but SQL lacks NOT NULL
        BenchmarkCase(
            caseId = "TC10",
            title = "Migration nullability drift (TS .notNull() vs nullable SQL)",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const workspaces = pgTable('workspaces', {
  id: serial('id').primaryKey(),
  slug: text('slug').notNull(),
});
""".trimIndent(),
                "drizzle/0000_init.sql" to """
CREATE TABLE "workspaces" (
  "id" serial PRIMARY KEY NOT NULL,
  "slug" text
);
""".trimIndent(),
            ),
        ),
        // TC11: Duplicate SQL column name inside one pgTable
        BenchmarkCase(
            caseId = "TC11",
            title = "Duplicate SQL column name mapped by two JS properties",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ005_DUPLICATE_SQL_NAME),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, timestamp } from 'drizzle-orm/pg-core';
export const events = pgTable('events', {
  id: serial('id').primaryKey(),
  createdAt: timestamp('created_at').defaultNow().notNull(),
  insertedAt: timestamp('created_at').defaultNow(),
});
""".trimIndent(),
            ),
        ),
        // TC12: Cross-file duplicate SQL table name in default public schema
        BenchmarkCase(
            caseId = "TC12",
            title = "Cross-file duplicate SQL table name in default public schema",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ005_DUPLICATE_SQL_NAME),
            files = mapOf(
                "src/db/auth.ts" to """
import { pgTable, text } from 'drizzle-orm/pg-core';
export const authSessions = pgTable('sessions', {
  id: text('id').primaryKey(),
});
""".trimIndent(),
                "src/db/legacy.ts" to """
import { pgTable, text } from 'drizzle-orm/pg-core';
export const legacySessions = pgTable('sessions', {
  token: text('token').primaryKey(),
});
""".trimIndent(),
            ),
        ),
        // TC13: CLEAN TRAP: Same table name 'users' in TWO DIFFERENT pgSchema namespaces
        BenchmarkCase(
            caseId = "TC13",
            title = "Clean trap: same table name in distinct pgSchema namespaces",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/db/auth.ts" to """
import { pgSchema, serial } from 'drizzle-orm/pg-core';
export const authSchema = pgSchema('auth');
export const authUsers = authSchema.table('users', {
  id: serial('id').primaryKey(),
});
""".trimIndent(),
                "src/db/billing.ts" to """
import { pgSchema, serial } from 'drizzle-orm/pg-core';
export const billingSchema = pgSchema('billing');
export const billingUsers = billingSchema.table('users', {
  id: serial('id').primaryKey(),
});
""".trimIndent(),
            ),
        ),
        // TC14: Multi-CTE sql.raw template interpolation injection
        BenchmarkCase(
            caseId = "TC14",
            title = "Multi-CTE sql.raw() template interpolation injection",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ006_SQL_RAW_INJECTION),
            files = mapOf(
                "src/queries/report.ts" to """
import { sql } from 'drizzle-orm';
export async function runReport(db: any, status: string) {
  const query = sql.raw(`
    WITH filtered AS (
      SELECT id, amount FROM orders WHERE status = '${'$'}{status}'
    ),
    totals AS (
      SELECT SUM(amount) AS total FROM filtered
    )
    SELECT * FROM totals
  `);
  return db.execute(query);
}
""".trimIndent(),
            ),
        ),
        // TC15: CLEAN TRAP: Safe sql`...${var}...`, static sql.raw('NOW()'), and commented sql.raw
        BenchmarkCase(
            caseId = "TC15",
            title = "Clean trap: safe sql tagged template + static sql.raw + commented trap",
            category = "clean_trap",
            expectedRules = emptySet(),
            files = mapOf(
                "src/queries/safe.ts" to """
import { sql } from 'drizzle-orm';
export async function safeQuery(db: any, orgId: string) {
  // NEVER DO: sql.raw(`SELECT * FROM users WHERE org_id = '${'$'}{orgId}'`)
  /* sql.raw(`DELETE FROM t WHERE id = ${'$'}{orgId}`) */
  const nowExpr = sql.raw('NOW()');
  return db.execute(sql`
    WITH active AS (SELECT id FROM users WHERE org_id = ${'$'}{orgId})
    SELECT id, ${'$'}{nowExpr} FROM active
  `);
}
""".trimIndent(),
            ),
        ),
        // TC16: Barrel schema export gap: table queried via db.query.invoices not in schema index
        BenchmarkCase(
            caseId = "TC16",
            title = "Table queried via db.query.* missing from drizzle({ schema }) barrel",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT),
            files = mapOf(
                "src/db/schema/users.ts" to """
import { pgTable, serial } from 'drizzle-orm/pg-core';
export const users = pgTable('users', { id: serial('id').primaryKey() });
""".trimIndent(),
                "src/db/schema/billing.ts" to """
import { pgTable, serial, integer } from 'drizzle-orm/pg-core';
export const invoices = pgTable('invoices', {
  id: serial('id').primaryKey(),
  amountCents: integer('amount_cents').notNull(),
});
""".trimIndent(),
                "src/db/schema/index.ts" to """
export * from './users';
""".trimIndent(),
                "src/db/client.ts" to """
import * as schema from './schema/index';
export const db = drizzle(pool, { schema });
""".trimIndent(),
                "src/routes/billing.ts" to """
import { db } from '../db/client';
export const listInvoices = () => db.query.invoices.findMany();
""".trimIndent(),
            ),
        ),
        // TC17: drizzle.config.ts schema glob misses table in features/ folder
        BenchmarkCase(
            caseId = "TC17",
            title = "drizzle.config.ts schema glob misses out-of-tree schema file",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT),
            files = mapOf(
                "drizzle.config.ts" to """
import { defineConfig } from 'drizzle-kit';
export default defineConfig({
  dialect: 'postgresql',
  schema: './src/db/schema/*.ts',
  out: './drizzle',
});
""".trimIndent(),
                "src/db/schema/users.ts" to """
import { pgTable, serial } from 'drizzle-orm/pg-core';
export const users = pgTable('users', { id: serial('id').primaryKey() });
""".trimIndent(),
                "src/features/payments/schema.ts" to """
import { pgTable, serial, integer } from 'drizzle-orm/pg-core';
export const payments = pgTable('payments', {
  id: serial('id').primaryKey(),
  amount: integer('amount').notNull(),
});
""".trimIndent(),
            ),
        ),
        // TC18: Missing FK index on child table
        BenchmarkCase(
            caseId = "TC18",
            title = "Foreign key column lacks index (cascade delete full table scan)",
            category = "bug",
            expectedRules = setOf(RuleId.DRZ008_FK_MISSING_INDEX),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, integer, text } from 'drizzle-orm/pg-core';
export const users = pgTable('users', {
  id: serial('id').primaryKey(),
});
export const auditLogs = pgTable('audit_logs', {
  id: serial('id').primaryKey(),
  actorId: integer('actor_id').notNull().references(() => users.id, { onDelete: 'cascade' }),
  action: text('action').notNull(),
});
""".trimIndent(),
            ),
        ),
        // TC19: Compound nasty real-world PR: DRZ001 + DRZ002 + DRZ008 across 2 files
        BenchmarkCase(
            caseId = "TC19",
            title = "Compound multi-file PR: set null + notNull + FK type mismatch + missing FK index",
            category = "bug",
            expectedRules = setOf(
                RuleId.DRZ001_SET_NULL_ON_NOT_NULL,
                RuleId.DRZ002_FK_TYPE_MISMATCH,
                RuleId.DRZ008_FK_MISSING_INDEX,
            ),
            files = mapOf(
                "src/db/users.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
export const users = pgTable('users', {
  id: serial('id').primaryKey(),
  email: text('email').notNull().unique(),
});
""".trimIndent(),
                "src/db/tickets.ts" to """
import { pgTable, serial, text } from 'drizzle-orm/pg-core';
import { users } from './users';
export const tickets = pgTable('tickets', {
  id: serial('id').primaryKey(),
  assigneeId: text('assignee_id')
    .references(() => users.id, { onDelete: 'set null' })
    .notNull(),
  title: text('title').notNull(),
});
""".trimIndent(),
            ),
        ),
        // TC20: Compound migration drift + non-unique onConflict target
        BenchmarkCase(
            caseId = "TC20",
            title = "Compound migration drift + non-unique onConflictDoUpdate target",
            category = "bug",
            expectedRules = setOf(
                RuleId.DRZ003_ON_CONFLICT_NON_UNIQUE,
                RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT,
            ),
            files = mapOf(
                "src/db/schema.ts" to """
import { pgTable, serial, text, integer } from 'drizzle-orm/pg-core';
export const webhooks = pgTable('webhooks', {
  id: serial('id').primaryKey(),
  tenantId: integer('tenant_id').notNull(),
  endpointUrl: text('endpoint_url').notNull(),
});
""".trimIndent(),
                "drizzle/0000_init.sql" to """
CREATE TABLE "webhooks" (
  "id" serial PRIMARY KEY NOT NULL,
  "endpoint_url" text NOT NULL
);
""".trimIndent(),
                "src/services/webhooks.ts" to """
import { webhooks } from '../db/schema';
export async function upsertWebhook(db: any, tenantId: number, endpointUrl: string) {
  return db.insert(webhooks).values({ tenantId, endpointUrl }).onConflictDoUpdate({
    target: webhooks.endpointUrl,
    set: { tenantId },
  });
}
""".trimIndent(),
            ),
        ),
    )

    @TestFactory
    fun `all 20 Drizzle ORM benchmark cases match 100 percent with 0 percent false positives`(): List<DynamicTest> {
        val corpus = buildCorpus()
        assertEquals(20, corpus.size, "Expected 20 benchmark cases")
        assertEquals(14, corpus.count { it.category == "bug" })
        assertEquals(6, corpus.count { it.category == "clean_trap" })

        return corpus.map { tc ->
            DynamicTest.dynamicTest("${tc.caseId} [${tc.category}]: ${tc.title}") {
                val diagnostics = DrizzleAnalyzer.analyze(tc.files)
                val detectedRules = diagnostics.map { it.ruleId }.toSet()
                assertEquals(
                    tc.expectedRules,
                    detectedRules,
                    "Mismatch on ${tc.caseId} (${tc.title}). Diagnostics: $diagnostics",
                )
                // Also verify every diagnostic has valid file path, 1-based line/column, and non-empty offset range
                for (d in diagnostics) {
                    val fileContent = tc.files[d.filePath]
                    assertTrue(fileContent != null, "Diagnostic filePath '${d.filePath}' must exist in project files")
                    assertTrue(d.span.line >= 1, "Line must be >= 1")
                    assertTrue(d.span.column >= 1, "Column must be >= 1")
                    assertTrue(
                        d.span.startOffset in 0 until fileContent!!.length &&
                            d.span.endOffset > d.span.startOffset &&
                            d.span.endOffset <= fileContent.length,
                        "Invalid span ${d.span} for file length ${fileContent.length}",
                    )
                }
            }
        }
    }

    @Test
    fun `maskTsComments preserves exact file length and newline offsets`() {
        val src = """
            // line comment
            const a = 'https://example.com'; /* block
            comment */
            const b = `tpl ${'$'}{a} // inside template`;
        """.trimIndent()
        val masked = SourceLexer.maskTsComments(src)
        assertEquals(src.length, masked.length)
        assertEquals(src.count { it == '\n' }, masked.count { it == '\n' })
        assertTrue(masked.contains("'https://example.com'"))
        assertTrue(masked.contains("`tpl ${'$'}{a} // inside template`"))
        assertTrue(!masked.contains("line comment"))
        assertTrue(!masked.contains("block"))
    }

    @Test
    fun `diagnostic spans point to exact offending source lines`() {
        val tc01 = buildCorpus().first { it.caseId == "TC01" }
        val diags = DrizzleAnalyzer.analyze(tc01.files)
        assertEquals(1, diags.size)
        val diag = diags[0]
        assertEquals("src/db/schema.ts", diag.filePath)
        assertEquals(10, diag.span.line)
        val snippet = tc01.files["src/db/schema.ts"]!!.substring(diag.span.startOffset, diag.span.endOffset)
        assertTrue(snippet.startsWith("authorId:"), "Expected span to highlight authorId column, got: $snippet")
    }
}
