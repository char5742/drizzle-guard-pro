package com.autotroph.drizzleguard.core

enum class Severity(val label: String) {
    ERROR("ERROR"),
    WARNING("WARNING"),
    WEAK_WARNING("INFO"),
}

enum class RuleId(
    val code: String,
    val title: String,
    val defaultSeverity: Severity,
    val summary: String,
) {
    DRZ001_SET_NULL_ON_NOT_NULL(
        code = "DRZ001",
        title = "SET NULL on NOT NULL column",
        defaultSeverity = Severity.ERROR,
        summary = "Column has .notNull() AND .references(..., { onDelete: 'set null' }) -> runtime DB error",
    ),
    DRZ002_FK_TYPE_MISMATCH(
        code = "DRZ002",
        title = "Foreign key type mismatch",
        defaultSeverity = Severity.ERROR,
        summary = "Foreign key SQL type family mismatches referenced column type across schema files",
    ),
    DRZ003_ON_CONFLICT_NON_UNIQUE(
        code = "DRZ003",
        title = "Non-unique onConflict target",
        defaultSeverity = Severity.ERROR,
        summary = "onConflictDoUpdate/Nothing target lacks matching PK/unique/uniqueIndex constraint (PG 42P10)",
    ),
    DRZ004_SCHEMA_MIGRATION_DRIFT(
        code = "DRZ004",
        title = "Schema vs. SQL migration drift",
        defaultSeverity = Severity.WARNING,
        summary = "Drizzle TypeScript schema diverges from replayed SQL migration state (missing column/table or NOT NULL drift)",
    ),
    DRZ005_DUPLICATE_SQL_NAME(
        code = "DRZ005",
        title = "Duplicate SQL identifier",
        defaultSeverity = Severity.ERROR,
        summary = "Duplicate SQL column name in table or duplicate SQL table name in same DB schema namespace",
    ),
    DRZ006_SQL_RAW_INJECTION(
        code = "DRZ006",
        title = "SQL injection in sql.raw()",
        defaultSeverity = Severity.ERROR,
        summary = "Unparameterized template interpolation \${...} inside sql.raw(...)",
    ),
    DRZ007_UNREGISTERED_SCHEMA_EXPORT(
        code = "DRZ007",
        title = "Unregistered Drizzle schema export",
        defaultSeverity = Severity.WARNING,
        summary = "Table queried via db.query.* missing from drizzle({ schema }) export or drizzle.config.ts glob",
    ),
    DRZ008_FK_MISSING_INDEX(
        code = "DRZ008",
        title = "Unindexed foreign key column",
        defaultSeverity = Severity.WARNING,
        summary = "Foreign key column has no index/uniqueIndex/PK leading column (cascade delete & join table scan)",
    ),
}

data class TextSpan(
    val startOffset: Int,
    val endOffset: Int,
    val line: Int,
    val column: Int,
)

data class DrizzleDiagnostic(
    val ruleId: RuleId,
    val severity: Severity,
    val filePath: String,
    val span: TextSpan,
    val message: String,
)

data class IndexedSegment(
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
)

data class DuplicateColumnRef(
    val sqlName: String,
    val jsName: String,
    val span: TextSpan,
)

data class ColumnDef(
    val jsName: String,
    val sqlName: String,
    val builderType: String,
    val typeFamily: String,
    val span: TextSpan,
    val notNull: Boolean = false,
    val isPk: Boolean = false,
    val isUnique: Boolean = false,
    val fkRefTableVar: String? = null,
    val fkRefColJs: String? = null,
    val fkOnDelete: String? = null,
)

data class TableDef(
    val filePath: String,
    val jsVar: String,
    val dbSchema: String,
    val sqlName: String,
    val span: TextSpan,
    val columns: MutableMap<String, ColumnDef> = linkedMapOf(),
    val duplicateSqlCols: MutableList<DuplicateColumnRef> = mutableListOf(),
    val uniqueSets: MutableList<List<String>> = mutableListOf(),
    val indexedLeadingCols: MutableSet<String> = linkedSetOf(),
)

data class SqlTableState(
    val sqlName: String,
    val columns: MutableMap<String, Boolean> = linkedMapOf(), // col_sql_name -> notNull
)
