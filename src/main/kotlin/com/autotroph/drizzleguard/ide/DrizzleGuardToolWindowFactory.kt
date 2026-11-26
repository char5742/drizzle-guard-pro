package com.autotroph.drizzleguard.ide

import com.autotroph.drizzleguard.core.DrizzleDiagnostic
import com.autotroph.drizzleguard.core.Severity
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel

class DrizzleGuardToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = DrizzleGuardPanel(project)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

class DrizzleGuardPanel(private val project: Project) : JPanel(BorderLayout()) {

    private val tableModel = DiagnosticsTableModel()
    private val table = JBTable(tableModel)
    private val statusLabel = JBLabel("Click 'Scan Project' or Tools > Scan Drizzle Schema & Migrations to inspect your workspace.")
    private var virtualFiles: Map<String, VirtualFile> = emptyMap()

    init {
        val topBar = JPanel(BorderLayout())
        topBar.border = BorderFactory.createEmptyBorder(6, 8, 6, 8)

        val actionsPanel = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0))
        val scanButton = JButton("Scan Project")
        scanButton.addActionListener {
            statusLabel.text = "Scanning project..."
            DrizzleGuardService.getInstance(project).runProjectScan(
                activateToolWindow = false,
                showNotification = false,
            )
        }
        actionsPanel.add(scanButton)
        topBar.add(actionsPanel, BorderLayout.WEST)
        topBar.add(statusLabel, BorderLayout.CENTER)

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.autoCreateRowSorter = true
        table.columnModel.getColumn(0).preferredWidth = 75
        table.columnModel.getColumn(1).preferredWidth = 75
        table.columnModel.getColumn(2).preferredWidth = 260
        table.columnModel.getColumn(3).preferredWidth = 580

        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    val viewRow = table.selectedRow
                    if (viewRow >= 0) {
                        val modelRow = table.convertRowIndexToModel(viewRow)
                        navigateTo(tableModel.getRow(modelRow))
                    }
                }
            }
        })

        add(topBar, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)

        DrizzleGuardService.getInstance(project).addListener { result ->
            updateResult(result)
        }
    }

    private fun updateResult(result: ProjectScanResult) {
        virtualFiles = result.virtualFiles
        tableModel.setRows(result.diagnostics)
        val errors = result.diagnostics.count { it.severity == Severity.ERROR }
        val warnings = result.diagnostics.count { it.severity != Severity.ERROR }
        statusLabel.text = "Scanned ${result.scannedFileCount} files in ${result.elapsedMs} ms — " +
            "$errors error(s), $warnings warning(s). Double-click a row to jump to source."
    }

    private fun navigateTo(diag: DrizzleDiagnostic) {
        val vf = virtualFiles[diag.filePath] ?: return
        val line = (diag.span.line - 1).coerceAtLeast(0)
        val col = (diag.span.column - 1).coerceAtLeast(0)
        OpenFileDescriptor(project, vf, line, col).navigate(true)
    }

    private class DiagnosticsTableModel : AbstractTableModel() {
        private val columns = arrayOf("Severity", "Rule", "Location", "Message")
        private var rows: List<DrizzleDiagnostic> = emptyList()

        fun setRows(newRows: List<DrizzleDiagnostic>) {
            rows = newRows
            fireTableDataChanged()
        }

        fun getRow(index: Int): DrizzleDiagnostic = rows[index]

        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = columns.size
        override fun getColumnName(column: Int): String = columns[column]

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
            val d = rows[rowIndex]
            return when (columnIndex) {
                0 -> d.severity.label
                1 -> d.ruleId.code
                2 -> "${d.filePath}:${d.span.line}:${d.span.column}"
                3 -> d.message
                else -> ""
            }
        }
    }
}
