package com.autotroph.drizzleguard.ide

import com.autotroph.drizzleguard.core.SourceLexer
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile

data class ProjectSnapshot(
    val files: Map<String, String>,
    val virtualFiles: Map<String, VirtualFile>,
    val isDrizzleProject: Boolean,
)

object DrizzleProjectScanner {

    private val EXCLUDED_DIRS = setOf(
        "node_modules",
        ".git",
        ".next",
        ".nuxt",
        "dist",
        "build",
        "out",
        ".turbo",
        ".cache",
        "coverage",
        ".idea",
        ".gradle",
        ".vscode",
        ".output",
        ".svelte-kit",
        "target",
    )

    private const val MAX_FILE_BYTES = 512L * 1024L
    private const val MAX_SCAN_FILES = 2000

    fun isRelevantCodeFile(name: String): Boolean =
        SourceLexer.isTsOrJsFile(name) || SourceLexer.isSqlFile(name)

    fun relativePath(rootDir: VirtualFile, file: VirtualFile): String? {
        val rel = VfsUtilCore.getRelativePath(file, rootDir, '/') ?: return null
        return SourceLexer.normalizePath(rel)
    }

    /**
     * Quickly checks whether the project uses Drizzle ORM by inspecting top-level config files,
     * package.json, or an already-known current file text.
     */
    fun isLikelyDrizzleProject(project: Project, activeFileText: String? = null): Boolean {
        if (activeFileText != null &&
            (activeFileText.contains("drizzle-orm") || activeFileText.contains("drizzle-kit"))
        ) {
            return true
        }

        return ReadAction.compute<Boolean, Throwable> {
            val root = project.guessProjectDir() ?: return@compute false
            val configNames = listOf(
                "drizzle.config.ts",
                "drizzle.config.js",
                "drizzle.config.mts",
                "drizzle.config.mjs",
                "drizzle.config.cjs",
            )
            for (cfg in configNames) {
                if (root.findChild(cfg) != null) return@compute true
            }
            val pkg = root.findChild("package.json")
            if (pkg != null && !pkg.isDirectory && pkg.length <= MAX_FILE_BYTES) {
                val text = readFileText(pkg)
                if (text != null && (text.contains("\"drizzle-orm\"") || text.contains("\"drizzle-kit\""))) {
                    return@compute true
                }
            }
            false
        }
    }

    /**
     * Collects a snapshot of relevant TS/JS/SQL files in the project, substituting live unsaved
     * editor document buffers so real-time typing updates diagnostics immediately.
     */
    fun collectSnapshot(
        project: Project,
        overridePath: String? = null,
        overrideText: String? = null,
    ): ProjectSnapshot {
        return ReadAction.compute<ProjectSnapshot, Throwable> {
            val root = project.guessProjectDir()
                ?: return@compute ProjectSnapshot(emptyMap(), emptyMap(), isDrizzleProject = false)

            val files = linkedMapOf<String, String>()
            val virtualFiles = linkedMapOf<String, VirtualFile>()
            var detectedDrizzle = false
            var scannedCount = 0

            val pkg = root.findChild("package.json")
            if (pkg != null && !pkg.isDirectory && pkg.length <= MAX_FILE_BYTES) {
                val pkgText = readFileText(pkg)
                if (pkgText != null && (pkgText.contains("\"drizzle-orm\"") || pkgText.contains("\"drizzle-kit\""))) {
                    detectedDrizzle = true
                }
            }

            VfsUtilCore.iterateChildrenRecursively(
                root,
                { vf ->
                    if (vf.isDirectory) {
                        vf.name !in EXCLUDED_DIRS
                    } else {
                        true
                    }
                },
            ) { vf ->
                if (scannedCount >= MAX_SCAN_FILES) {
                    return@iterateChildrenRecursively false
                }
                if (!vf.isDirectory && vf.length <= MAX_FILE_BYTES) {
                    val name = vf.name
                    if (name.startsWith("drizzle.config.")) {
                        detectedDrizzle = true
                    }
                    if (isRelevantCodeFile(name)) {
                        val rel = relativePath(root, vf)
                        if (rel != null) {
                            val content = if (overridePath != null && overrideText != null && rel == overridePath) {
                                overrideText
                            } else {
                                readFileText(vf)
                            }
                            if (content != null) {
                                if (!detectedDrizzle &&
                                    (content.contains("drizzle-orm") || content.contains("drizzle-kit"))
                                ) {
                                    detectedDrizzle = true
                                }
                                files[rel] = content
                                virtualFiles[rel] = vf
                                scannedCount++
                            }
                        }
                    }
                }
                true
            }

            if (overridePath != null && overrideText != null && overridePath !in files) {
                files[overridePath] = overrideText
                if (overrideText.contains("drizzle-orm") || overrideText.contains("drizzle-kit")) {
                    detectedDrizzle = true
                }
            }

            ProjectSnapshot(
                files = files,
                virtualFiles = virtualFiles,
                isDrizzleProject = detectedDrizzle,
            )
        }
    }

    private fun readFileText(vf: VirtualFile): String? {
        val cachedDoc = FileDocumentManager.getInstance().getCachedDocument(vf)
        if (cachedDoc != null) {
            return cachedDoc.text
        }
        return runCatching { VfsUtilCore.loadText(vf) }.getOrNull()
    }
}
