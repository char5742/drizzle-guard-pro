package com.autotroph.drizzleguard.ide

import com.autotroph.drizzleguard.core.DrizzleAnalyzer
import com.autotroph.drizzleguard.core.DrizzleDiagnostic
import com.autotroph.drizzleguard.core.Severity
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiFile

data class DrizzleAnnotationInput(
    val targetRelPath: String,
    val files: Map<String, String>,
)

/**
 * Real-time editor annotator for Drizzle ORM TypeScript, JavaScript, and SQL migration files.
 * Uses only standard IntelliJ Platform APIs so it works across WebStorm, IntelliJ IDEA, PhpStorm, GoLand, etc.
 */
class DrizzleExternalAnnotator : ExternalAnnotator<DrizzleAnnotationInput, List<DrizzleDiagnostic>>(), DumbAware {

    override fun collectInformation(file: PsiFile): DrizzleAnnotationInput? {
        return collectInternal(file, file.text)
    }

    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): DrizzleAnnotationInput? {
        return collectInternal(file, editor.document.text)
    }

    private fun collectInternal(file: PsiFile, liveText: String): DrizzleAnnotationInput? {
        val vf = file.virtualFile ?: return null
        if (!DrizzleProjectScanner.isRelevantCodeFile(vf.name)) return null

        val project = file.project
        if (project.isDisposed) return null
        if (!DrizzleProjectScanner.isLikelyDrizzleProject(project, liveText)) return null

        val rootDir = project.guessProjectDir() ?: return null
        val relPath = DrizzleProjectScanner.relativePath(rootDir, vf) ?: return null

        val snapshot = DrizzleProjectScanner.collectSnapshot(
            project = project,
            overridePath = relPath,
            overrideText = liveText,
        )
        if (!snapshot.isDrizzleProject) return null

        return DrizzleAnnotationInput(
            targetRelPath = relPath,
            files = snapshot.files,
        )
    }

    override fun doAnnotate(collectedInfo: DrizzleAnnotationInput?): List<DrizzleDiagnostic> {
        if (collectedInfo == null) return emptyList()
        return DrizzleAnalyzer.analyze(collectedInfo.files)
            .filter { it.filePath == collectedInfo.targetRelPath }
    }

    override fun apply(file: PsiFile, annotationResult: List<DrizzleDiagnostic>?, holder: AnnotationHolder) {
        if (annotationResult.isNullOrEmpty()) return
        val maxLen = file.textLength
        if (maxLen <= 0) return

        for (diag in annotationResult) {
            val start = diag.span.startOffset.coerceIn(0, maxLen - 1)
            val end = diag.span.endOffset.coerceIn(start + 1, maxLen)
            val range = TextRange(start, end)
            val severity = when (diag.severity) {
                Severity.ERROR -> HighlightSeverity.ERROR
                Severity.WARNING -> HighlightSeverity.WARNING
                Severity.WEAK_WARNING -> HighlightSeverity.WEAK_WARNING
            }
            val shortMsg = "[${diag.ruleId.code}] ${diag.message}"
            val tooltipHtml = buildString {
                append("<html><b>Drizzle Guard Pro — ")
                append(StringUtil.escapeXmlEntities(diag.ruleId.code))
                append(": ")
                append(StringUtil.escapeXmlEntities(diag.ruleId.title))
                append("</b><br/>")
                append(StringUtil.escapeXmlEntities(diag.message))
                append("</html>")
            }

            holder.newAnnotation(severity, shortMsg)
                .range(range)
                .tooltip(tooltipHtml)
                .create()
        }
    }
}
