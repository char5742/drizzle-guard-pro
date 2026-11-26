package com.autotroph.drizzleguard.core

/**
 * Deterministic, cross-file static analyzer for Drizzle ORM schemas, queries, and SQL migrations.
 * Ported directly from the verified G3_EDGE engine (DRZ001–DRZ008, 100% benchmark precision/recall).
 */
object DrizzleAnalyzer {

    private val SCHEMA_VAR_RE = Regex("""const\s+(\w+)\s*=\s*(?:pgSchema|mysqlSchema)\s*\(\s*['"]([^'"]+)['"]\s*\)""")
    private val NAMED_IMPORT_RE = Regex("""import\s+\{([^}]+)\}\s+from\s+['"]([^'"]+)['"]""")
    private val ALIAS_SPEC_RE = Regex("""(\w+)\s+as\s+(\w+)""")
    private val REEXPORT_STAR_RE = Regex("""export\s+\*\s+from\s+['"]([^'"]+)['"]""")
    private val TABLE_DECL_RE = Regex("""(?:export\s+)?const\s+(\w+)\s*=\s*(?:(pgTable|mysqlTable|sqliteTable)|(\w+)\.table)\s*\(""")
    private val STRING_LITERAL_RE = Regex("""^['"]([^'"]+)['"]""")
    private val PROP_ENTRY_RE = Regex("""^(\w+)\s*:\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val BUILDER_CALL_RE = Regex("""^(\w+)\s*\(\s*['"]([^'"]+)['"]""")
    private val REFERENCES_RE = Regex("""\.references\s*\(""")
    private val ARROW_REF_RE = Regex("""=>\s*(\w+)\.(\w+)""")
    private val ON_DELETE_RE = Regex("""onDelete\s*:\s*['"]([^'"]+)['"]""")
    private val INDEX_ON_RE = Regex("""(uniqueIndex|index|unique)\s*\([^)]*\)\.on\s*\(""")
    private val EXTRA_PK_RE = Regex("""primaryKey\s*\(\s*\{\s*columns\s*:\s*\[([^\]]+)\]""")
    private val COL_ACCESS_RE = Regex("""\w+\.(\w+)""")
    private val SQL_RAW_RE = Regex("""\bsql\.raw\s*\(""")
    private val ON_CONFLICT_RE = Regex("""\bonConflictDo(?:Update|Nothing)\s*\(""")
    private val TARGET_PROP_RE = Regex("""target\s*:\s*(\[[^\]]+\]|\w+\.\w+)""", RegexOption.DOT_MATCHES_ALL)
    private val TBL_COL_PAIR_RE = Regex("""(\w+)\.(\w+)""")
    private val CONFIG_SCHEMA_SINGLE_RE = Regex("""schema\s*:\s*['"]([^'"]+)['"]""")
    private val CONFIG_SCHEMA_ARRAY_RE = Regex("""schema\s*:\s*\[([^\]]+)\]""", RegexOption.DOT_MATCHES_ALL)
    private val QUOTED_STR_RE = Regex("""['"]([^'"]+)['"]""")
    private val STAR_IMPORT_RE = Regex("""import\s+\*\s+as\s+(\w+)\s+from\s+['"]([^'"]+)['"]""")
    private val DB_QUERY_RE = Regex("""\bdb\.query\.(\w+)\.""")

    fun analyze(rawFiles: Map<String, String>): List<DrizzleDiagnostic> {
        val files = linkedMapOf<String, String>()
        for ((k, v) in rawFiles) {
            files[SourceLexer.normalizePath(k)] = v
        }

        val availableFiles = files.keys
        val maskedTs = linkedMapOf<String, String>()
        val lineIndices = hashMapOf<String, SourceLexer.LineIndex>()

        for ((path, src) in files) {
            if (SourceLexer.isTsOrJsFile(path)) {
                maskedTs[path] = SourceLexer.maskTsComments(src)
                lineIndices[path] = SourceLexer.LineIndex(src)
            }
        }

        val diagnostics = mutableListOf<DrizzleDiagnostic>()

        // Step 1: Parse schema namespaces, imports, barrel re-exports, and table definitions
        val tablesByFileVar = linkedMapOf<Pair<String, String>, TableDef>()
        val allTables = mutableListOf<TableDef>()
        val importsByFile = hashMapOf<String, Map<String, Pair<String, String>>>()
        val reexportsByFile = hashMapOf<String, List<String>>()

        for ((path, src) in maskedTs) {
            val lineIdx = lineIndices[path]!!

            val schemaVars = hashMapOf<String, String>()
            for (sm in SCHEMA_VAR_RE.findAll(src)) {
                schemaVars[sm.groupValues[1]] = sm.groupValues[2]
            }

            val fImp = hashMapOf<String, Pair<String, String>>()
            for (im in NAMED_IMPORT_RE.findAll(src)) {
                val specList = im.groupValues[1]
                val relMod = im.groupValues[2]
                if (!relMod.startsWith(".")) continue
                val targetFile = SourceLexer.resolveRelativePath(path, relMod, availableFiles)
                for (rawItem in specList.split(',')) {
                    val item = rawItem.trim()
                    if (item.isEmpty()) continue
                    val am = ALIAS_SPEC_RE.matchEntire(item)
                    if (am != null) {
                        fImp[am.groupValues[2]] = targetFile to am.groupValues[1]
                    } else {
                        fImp[item] = targetFile to item
                    }
                }
            }
            importsByFile[path] = fImp

            val reexports = mutableListOf<String>()
            for (rm in REEXPORT_STAR_RE.findAll(src)) {
                val relMod = rm.groupValues[1]
                if (relMod.startsWith(".")) {
                    reexports.add(SourceLexer.resolveRelativePath(path, relMod, availableFiles))
                }
            }
            reexportsByFile[path] = reexports

            for (tm in TABLE_DECL_RE.findAll(src)) {
                val jsVar = tm.groupValues[1]
                val schemaVar = tm.groupValues[3].ifEmpty { null }
                val dbSchema = if (schemaVar != null) schemaVars[schemaVar] ?: "public" else "public"
                val openParen = tm.range.last
                val (callBlock, _) = SourceLexer.extractBalanced(src, openParen, '(', ')')
                if (callBlock.length < 2) continue
                val inner = callBlock.substring(1, callBlock.length - 1)
                val innerBaseOffset = openParen + 1
                val args = SourceLexer.splitTopLevelWithOffsets(inner, innerBaseOffset, ',')
                if (args.size < 2) continue

                val mTname = STRING_LITERAL_RE.find(args[0].text) ?: continue
                val sqlTname = mTname.groupValues[1]
                val tableSpan = lineIdx.span(tm.range.first, args[0].endOffset)

                val tdef = TableDef(
                    filePath = path,
                    jsVar = jsVar,
                    dbSchema = dbSchema,
                    sqlName = sqlTname,
                    span = tableSpan,
                )

                // Parse columns object literal (arg 1)
                val colsSeg = args[1]
                val colsArg = colsSeg.text
                if (colsArg.startsWith("{") && colsArg.endsWith("}")) {
                    val seenSqlCols = hashSetOf<String>()
                    val colsInner = colsArg.substring(1, colsArg.length - 1)
                    val colsBaseOffset = colsSeg.startOffset + 1
                    for (propSeg in SourceLexer.splitTopLevelWithOffsets(colsInner, colsBaseOffset, ',')) {
                        val pm = PROP_ENTRY_RE.find(propSeg.text) ?: continue
                        val jsCol = pm.groupValues[1]
                        val chain = pm.groupValues[2].trim()
                        val bm = BUILDER_CALL_RE.find(chain) ?: continue
                        val btype = bm.groupValues[1]
                        val sqlCol = bm.groupValues[2]
                        val colSpan = lineIdx.span(propSeg.startOffset, propSeg.endOffset)

                        if (sqlCol in seenSqlCols) {
                            tdef.duplicateSqlCols.add(DuplicateColumnRef(sqlCol, jsCol, colSpan))
                        }
                        seenSqlCols.add(sqlCol)

                        val isPk = chain.contains(".primaryKey(")
                        val isUnique = chain.contains(".unique(") || isPk
                        val notNull = chain.contains(".notNull(") || isPk

                        var fkTbl: String? = null
                        var fkCol: String? = null
                        var fkOnDel: String? = null
                        val refMatch = REFERENCES_RE.find(chain)
                        if (refMatch != null) {
                            val (refBlock, _) = SourceLexer.extractBalanced(chain, refMatch.range.last, '(', ')')
                            val rmTarget = ARROW_REF_RE.find(refBlock)
                            if (rmTarget != null) {
                                fkTbl = rmTarget.groupValues[1]
                                fkCol = rmTarget.groupValues[2]
                            }
                            val rmDel = ON_DELETE_RE.find(refBlock)
                            if (rmDel != null) {
                                fkOnDel = rmDel.groupValues[1].lowercase()
                            }
                        }

                        val cdef = ColumnDef(
                            jsName = jsCol,
                            sqlName = sqlCol,
                            builderType = btype,
                            typeFamily = SourceLexer.TYPE_FAMILIES[btype] ?: btype,
                            span = colSpan,
                            notNull = notNull,
                            isPk = isPk,
                            isUnique = isUnique,
                            fkRefTableVar = fkTbl,
                            fkRefColJs = fkCol,
                            fkOnDelete = fkOnDel,
                        )
                        tdef.columns[jsCol] = cdef
                        if (isUnique) {
                            tdef.uniqueSets.add(listOf(jsCol))
                            tdef.indexedLeadingCols.add(jsCol)
                        }
                    }
                }

                // Parse extraConfig callback (arg 2): uniqueIndex, index, unique, primaryKey
                if (args.size >= 3) {
                    val extra = args[2].text
                    for (uim in INDEX_ON_RE.findAll(extra)) {
                        val kind = uim.groupValues[1]
                        val (onBlock, _) = SourceLexer.extractBalanced(extra, uim.range.last, '(', ')')
                        val colRefs = COL_ACCESS_RE.findAll(onBlock).map { it.groupValues[1] }.toList()
                        if (colRefs.isNotEmpty()) {
                            tdef.indexedLeadingCols.add(colRefs[0])
                            if (kind == "uniqueIndex" || kind == "unique") {
                                tdef.uniqueSets.add(colRefs)
                            }
                        }
                    }
                    for (pkm in EXTRA_PK_RE.findAll(extra)) {
                        val colRefs = COL_ACCESS_RE.findAll(pkm.groupValues[1]).map { it.groupValues[1] }.toList()
                        if (colRefs.isNotEmpty()) {
                            tdef.uniqueSets.add(colRefs)
                            tdef.indexedLeadingCols.add(colRefs[0])
                        }
                    }
                }

                tablesByFileVar[path to jsVar] = tdef
                allTables.add(tdef)
            }
        }

        fun resolveTable(fromFile: String, localVar: String): TableDef? {
            tablesByFileVar[fromFile to localVar]?.let { return it }
            val imp = importsByFile[fromFile]?.get(localVar)
            if (imp != null) {
                tablesByFileVar[imp]?.let { return it }
            }
            val matches = allTables.filter { it.jsVar == localVar }
            return if (matches.size == 1) matches[0] else null
        }

        // Step 2: Check DRZ001, DRZ002, DRZ005, DRZ008 on all parsed tables
        val seenNsTables = linkedMapOf<Pair<String, String>, TableDef>()
        for (t in allTables) {
            // DRZ005: duplicate SQL column inside table
            for (dup in t.duplicateSqlCols) {
                diagnostics.add(
                    DrizzleDiagnostic(
                        ruleId = RuleId.DRZ005_DUPLICATE_SQL_NAME,
                        severity = RuleId.DRZ005_DUPLICATE_SQL_NAME.defaultSeverity,
                        filePath = t.filePath,
                        span = dup.span,
                        message = "Duplicate SQL column name '${dup.sqlName}' in table '${t.sqlName}' (property '${dup.jsName}').",
                    )
                )
            }

            // DRZ005: duplicate SQL table name within same DB schema namespace
            val nsKey = t.dbSchema to t.sqlName
            val prevTable = seenNsTables[nsKey]
            if (prevTable != null) {
                diagnostics.add(
                    DrizzleDiagnostic(
                        ruleId = RuleId.DRZ005_DUPLICATE_SQL_NAME,
                        severity = RuleId.DRZ005_DUPLICATE_SQL_NAME.defaultSeverity,
                        filePath = t.filePath,
                        span = t.span,
                        message = "Duplicate SQL table name '${t.sqlName}' in schema '${t.dbSchema}' (already declared in ${prevTable.filePath}).",
                    )
                )
            } else {
                seenNsTables[nsKey] = t
            }

            for (col in t.columns.values) {
                if (col.fkRefTableVar != null) {
                    // DRZ001: .notNull() + onDelete: 'set null'
                    if (col.notNull && col.fkOnDelete == "set null") {
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ001_SET_NULL_ON_NOT_NULL,
                                severity = RuleId.DRZ001_SET_NULL_ON_NOT_NULL.defaultSeverity,
                                filePath = t.filePath,
                                span = col.span,
                                message = "Column '${col.jsName}' ('${col.sqlName}') combines .notNull() with onDelete: 'set null', which causes a runtime constraint violation on parent deletion.",
                            )
                        )
                    }

                    // DRZ002: FK type family mismatch across resolved files/aliases
                    val refTbl = resolveTable(t.filePath, col.fkRefTableVar)
                    val refCol = if (refTbl != null && col.fkRefColJs != null) refTbl.columns[col.fkRefColJs] else null
                    if (refTbl != null && refCol != null && col.typeFamily != refCol.typeFamily) {
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ002_FK_TYPE_MISMATCH,
                                severity = RuleId.DRZ002_FK_TYPE_MISMATCH.defaultSeverity,
                                filePath = t.filePath,
                                span = col.span,
                                message = "Foreign key '${t.jsVar}.${col.jsName}' has type '${col.builderType}' (${col.typeFamily}), which mismatches referenced '${refTbl.jsVar}.${refCol.jsName}' of type '${refCol.builderType}' (${refCol.typeFamily}).",
                            )
                        )
                    }

                    // DRZ008: FK missing index/unique/PK leading column
                    if (col.jsName !in t.indexedLeadingCols) {
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ008_FK_MISSING_INDEX,
                                severity = RuleId.DRZ008_FK_MISSING_INDEX.defaultSeverity,
                                filePath = t.filePath,
                                span = col.span,
                                message = "Foreign key column '${col.jsName}' ('${col.sqlName}') in table '${t.sqlName}' has no leading index, uniqueIndex, or primary key.",
                            )
                        )
                    }
                }
            }
        }

        // Step 3: Check DRZ003 (onConflictDoUpdate / onConflictDoNothing) & DRZ006 (sql.raw)
        for ((path, src) in maskedTs) {
            val lineIdx = lineIndices[path]!!

            // DRZ006: sql.raw with template literal containing ${...}
            for (sm in SQL_RAW_RE.findAll(src)) {
                val (argBlock, endIdx) = SourceLexer.extractBalanced(src, sm.range.last, '(', ')')
                if (argBlock.contains('`') && argBlock.contains("\${")) {
                    diagnostics.add(
                        DrizzleDiagnostic(
                            ruleId = RuleId.DRZ006_SQL_RAW_INJECTION,
                            severity = RuleId.DRZ006_SQL_RAW_INJECTION.defaultSeverity,
                            filePath = path,
                            span = lineIdx.span(sm.range.first, endIdx),
                            message = "Unparameterized template interpolation \${...} inside sql.raw() risks SQL injection. Use tagged sql`...` template parameters instead.",
                        )
                    )
                }
            }

            // DRZ003: onConflictDoUpdate / onConflictDoNothing target validation
            for (cm in ON_CONFLICT_RE.findAll(src)) {
                val (callBlock, endIdx) = SourceLexer.extractBalanced(src, cm.range.last, '(', ')')
                val tm = TARGET_PROP_RE.find(callBlock) ?: continue
                val rawTarget = tm.groupValues[1]
                val pairs = TBL_COL_PAIR_RE.findAll(rawTarget).map { it.groupValues[1] to it.groupValues[2] }.toList()
                if (pairs.isEmpty()) continue
                val tblVar = pairs[0].first
                val targetCols = pairs.map { it.second }
                val targetSet = targetCols.toSet()
                val tdef = resolveTable(path, tblVar) ?: continue
                val matched = tdef.uniqueSets.any { it.toSet() == targetSet }
                if (!matched) {
                    val targetSpanStart = cm.range.last + tm.range.first
                    val targetSpanEnd = cm.range.last + tm.range.last + 1
                    diagnostics.add(
                        DrizzleDiagnostic(
                            ruleId = RuleId.DRZ003_ON_CONFLICT_NON_UNIQUE,
                            severity = RuleId.DRZ003_ON_CONFLICT_NON_UNIQUE.defaultSeverity,
                            filePath = path,
                            span = lineIdx.span(targetSpanStart.coerceAtMost(endIdx), targetSpanEnd.coerceAtMost(endIdx)),
                            message = "onConflict target [${targetCols.joinToString(", ")}] on table '${tdef.sqlName}' does not match any primaryKey, .unique(), or composite uniqueIndex (PostgreSQL 42P10).",
                        )
                    )
                }
            }
        }

        // Step 4: Check DRZ004 (Schema vs. Replayed SQL Migration State)
        val sqlTables = SqlMigrationReplayer.replay(files)
        if (sqlTables.isNotEmpty()) {
            for (t in allTables) {
                val st = sqlTables[t.sqlName]
                if (st == null) {
                    diagnostics.add(
                        DrizzleDiagnostic(
                            ruleId = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT,
                            severity = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT.defaultSeverity,
                            filePath = t.filePath,
                            span = t.span,
                            message = "Table '${t.sqlName}' is defined in Drizzle schema but missing from replayed SQL migrations.",
                        )
                    )
                    continue
                }
                for (col in t.columns.values) {
                    val sqlNotNull = st.columns[col.sqlName]
                    if (sqlNotNull == null) {
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT,
                                severity = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT.defaultSeverity,
                                filePath = t.filePath,
                                span = col.span,
                                message = "Column '${col.sqlName}' on table '${t.sqlName}' is missing from replayed SQL migrations. Run drizzle-kit generate.",
                            )
                        )
                    } else if (col.notNull != sqlNotNull) {
                        val tsState = if (col.notNull) "NOT NULL" else "NULLABLE"
                        val dbState = if (sqlNotNull) "NOT NULL" else "NULLABLE"
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT,
                                severity = RuleId.DRZ004_SCHEMA_MIGRATION_DRIFT.defaultSeverity,
                                filePath = t.filePath,
                                span = col.span,
                                message = "Nullability drift on '${t.sqlName}.${col.sqlName}': TypeScript schema declares $tsState but SQL migrations replay as $dbState.",
                            )
                        )
                    }
                }
            }
        }

        // Step 5: Check DRZ007 (drizzle.config.* glob coverage & drizzle({ schema }) barrel coverage)
        // 5a: drizzle.config.{ts,js,mts,mjs,cjs} schema glob coverage
        for ((path, src) in maskedTs) {
            val fileName = path.substringAfterLast('/')
            if (fileName.startsWith("drizzle.config.")) {
                val patterns = mutableListOf<String>()
                val arrMatch = CONFIG_SCHEMA_ARRAY_RE.find(src)
                if (arrMatch != null) {
                    for (qm in QUOTED_STR_RE.findAll(arrMatch.groupValues[1])) {
                        patterns.add(qm.groupValues[1])
                    }
                } else {
                    val singleMatch = CONFIG_SCHEMA_SINGLE_RE.find(src)
                    if (singleMatch != null) {
                        patterns.add(singleMatch.groupValues[1])
                    }
                }
                if (patterns.isNotEmpty()) {
                    for (t in allTables) {
                        val covered = patterns.any { pat -> SourceLexer.globMatches(t.filePath, pat) }
                        if (!covered) {
                            diagnostics.add(
                                DrizzleDiagnostic(
                                    ruleId = RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT,
                                    severity = RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT.defaultSeverity,
                                    filePath = t.filePath,
                                    span = t.span,
                                    message = "Table '${t.jsVar}' in '${t.filePath}' is not matched by schema pattern ${patterns.joinToString(", ")} in '$path'.",
                                )
                            )
                        }
                    }
                }
            }
        }

        // 5b: drizzle(pool, { schema }) barrel coverage for db.query.<tbl>
        var exportedVars: MutableSet<String>? = null
        for ((path, src) in maskedTs) {
            for (dm in STAR_IMPORT_RE.findAll(src)) {
                val alias = dm.groupValues[1]
                val relTarget = dm.groupValues[2]
                if (!relTarget.startsWith(".")) continue
                val drizzleRe = Regex("""drizzle\s*\([^)]*\{\s*(?:schema\s*:\s*)?${Regex.escape(alias)}\s*[,}]""")
                if (drizzleRe.containsMatchIn(src)) {
                    val barrelFile = SourceLexer.resolveRelativePath(path, relTarget, availableFiles)
                    val vars = exportedVars ?: linkedSetOf<String>().also { exportedVars = it }
                    val stack = ArrayDeque<String>()
                    val visited = hashSetOf<String>()
                    stack.addLast(barrelFile)
                    while (stack.isNotEmpty()) {
                        val cur = stack.removeLast()
                        if (!visited.add(cur)) continue
                        for ((fp, jv) in tablesByFileVar.keys) {
                            if (fp == cur) vars.add(jv)
                        }
                        for (sub in reexportsByFile[cur].orEmpty()) {
                            stack.addLast(sub)
                        }
                    }
                }
            }
        }

        val registered = exportedVars
        if (registered != null) {
            for ((path, src) in maskedTs) {
                val lineIdx = lineIndices[path]!!
                for (qm in DB_QUERY_RE.findAll(src)) {
                    val qTbl = qm.groupValues[1]
                    if (qTbl !in registered) {
                        diagnostics.add(
                            DrizzleDiagnostic(
                                ruleId = RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT,
                                severity = RuleId.DRZ007_UNREGISTERED_SCHEMA_EXPORT.defaultSeverity,
                                filePath = path,
                                span = lineIdx.span(qm.range.first, qm.range.last + 1),
                                message = "Table '$qTbl' is queried via db.query.$qTbl but is missing from the schema barrel passed to drizzle({ schema }).",
                            )
                        )
                    }
                }
            }
        }

        return diagnostics.sortedWith(
            compareBy<DrizzleDiagnostic>({ it.filePath }, { it.span.line }, { it.span.column }, { it.ruleId.code })
        )
    }
}
