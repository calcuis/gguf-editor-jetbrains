package com.github.gguf.editor

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.TableUtil
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSplitPane
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Action
import javax.swing.table.AbstractTableModel

class GgufEditorDialog(
    private val project: Project,
    private val sourceFile: File
) : DialogWrapper(project, false) {

    private lateinit var gguf: GgufFile
    private val metadataModel = MetadataTableModel()
    private val tensorModel = TensorTableModel()
    private val searchField = JBTextField()
    private val metadataTable = JTable(metadataModel)
    private val tensorTable = JTable(tensorModel)
    private var darkMode = false

    init {
        title = "GGUF: ${sourceFile.name}"
        init()
        loadFile()
    }

    override fun createCenterPanel(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            preferredSize = Dimension(JBUI.scale(1080), JBUI.scale(720))
            border = JBUI.Borders.empty(12)
        }

        val titleLabel = JLabel(sourceFile.name).apply {
            font = font.deriveFont(font.style or java.awt.Font.BOLD, 18f)
        }
        val themeButton = JButton("Dark Mode").apply {
            addActionListener {
                darkMode = !darkMode
                text = if (darkMode) "Light Mode" else "Dark Mode"
                applyTheme(root)
            }
        }
        root.add(JPanel(BorderLayout()).apply {
            add(titleLabel, BorderLayout.WEST)
            add(themeButton, BorderLayout.EAST)
        }, BorderLayout.NORTH)

        configureTable(metadataTable)
        configureTable(tensorTable)
        tensorTable.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val row = tensorTable.rowAtPoint(e.point)
                val column = tensorTable.columnAtPoint(e.point)
                if (row >= 0 && column in setOf(4, 5)) {
                    tensorModel.setValueAt(null, row, column)
                }
            }
        })
        tensorTable.columnModel.getColumn(4).maxWidth = JBUI.scale(90)
        tensorTable.columnModel.getColumn(5).maxWidth = JBUI.scale(90)

        val controls = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(searchField, BorderLayout.CENTER)
            add(JPanel().apply {
                add(JButton("Search").apply { addActionListener { applySearch() } })
                add(JButton("Reset").apply {
                    addActionListener {
                        searchField.text = ""
                        tensorModel.clearHidden()
                        applySearch()
                    }
                })
                add(JButton("Save Changes").apply { addActionListener { saveAs() } })
            }, BorderLayout.EAST)
        }
        searchField.emptyText.text = "Search..."
        searchField.addActionListener { applySearch() }

        val metadataPanel = tablePanel("Metadata", metadataTable)
        val tensorPanel = tablePanel("Tensors", tensorTable)
        val split = JSplitPane(JSplitPane.VERTICAL_SPLIT, metadataPanel, tensorPanel).apply {
            resizeWeight = 0.42
            border = null
        }

        root.add(JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            add(controls, BorderLayout.NORTH)
            add(split, BorderLayout.CENTER)
        }, BorderLayout.CENTER)

        return root
    }

    override fun createActions(): Array<Action> = arrayOf(cancelAction)

    private fun loadFile() {
        metadataModel.setLoading()
        tensorModel.setLoading()
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { GgufIo.read(sourceFile) }
            SwingUtilities.invokeLater {
                result
                    .onSuccess {
                        gguf = it
                        applySearch()
                    }
                    .onFailure {
                        Messages.showErrorDialog(project, "Failed to read GGUF file:\n${it.message}", "GGUF Editor")
                        close(CANCEL_EXIT_CODE)
                    }
            }
        }
    }

    private fun applySearch() {
        if (!::gguf.isInitialized) return
        val term = searchField.text.trim()
        metadataModel.setRows(gguf.metadata.filter { row ->
            term.isBlank() || row.key.contains(term, ignoreCase = true) || displayValue(row.value).contains(term, ignoreCase = true)
        })
        tensorModel.setRows(gguf.tensors.mapIndexed { index, tensor -> IndexedTensor(index, tensor) }.filter { row ->
            val tensor = row.tensor
            term.isBlank() ||
                tensor.name.contains(term, ignoreCase = true) ||
                tensor.shape.joinToString(", ").contains(term, ignoreCase = true) ||
                GgmlQuantizationType.display(tensor.dtype).contains(term, ignoreCase = true)
        })
    }

    private fun saveAs() {
        if (!::gguf.isInitialized) return
        TableUtil.stopEditing(metadataTable)
        TableUtil.stopEditing(tensorTable)

        val defaultName = sourceFile.name.replace(Regex("\\.gguf$", RegexOption.IGNORE_CASE), "_edited.gguf")
        val chooser = JFileChooser(sourceFile.parentFile).apply {
            dialogTitle = "Save GGUF File"
            selectedFile = File(sourceFile.parentFile, defaultName)
        }
        if (chooser.showSaveDialog(window) != JFileChooser.APPROVE_OPTION) return
        val target = chooser.selectedFile.let {
            if (it.extension.equals("gguf", ignoreCase = true)) it else File("${it.absolutePath}.gguf")
        }
        if (target == sourceFile) {
            Messages.showErrorDialog(project, "Choose a different output file. The original GGUF file is not overwritten.", "GGUF Editor")
            return
        }

        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { GgufIo.write(gguf, target, tensorModel.deletedIndexes()) }
            SwingUtilities.invokeLater {
                result
                    .onSuccess { Messages.showInfoMessage(project, "GGUF file saved as ${target.name}", "GGUF Editor") }
                    .onFailure { Messages.showErrorDialog(project, "Failed to save GGUF file:\n${it.message}", "GGUF Editor") }
            }
        }
    }

    private fun configureTable(table: JTable) {
        table.fillsViewportHeight = true
        table.autoResizeMode = JTable.AUTO_RESIZE_LAST_COLUMN
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.rowHeight = JBUI.scale(28)
    }

    private fun tablePanel(label: String, table: JTable): JPanel =
        JPanel(BorderLayout()).apply {
            add(JLabel(label, SwingConstants.LEFT).apply {
                border = JBUI.Borders.emptyBottom(4)
                font = font.deriveFont(font.style or java.awt.Font.BOLD, 15f)
            }, BorderLayout.NORTH)
            add(JBScrollPane(table), BorderLayout.CENTER)
        }

    private fun applyTheme(root: JComponent) {
        val bg = if (darkMode) JBColor(0x1e1e1e, 0x1e1e1e) else JBColor.background()
        val fg = if (darkMode) JBColor.WHITE else JBColor.foreground()
        fun visit(component: java.awt.Component) {
            component.background = bg
            component.foreground = fg
            if (component is java.awt.Container) {
                component.components.forEach(::visit)
            }
        }
        visit(root)
        metadataTable.gridColor = if (darkMode) JBColor.DARK_GRAY else JBColor.LIGHT_GRAY
        tensorTable.gridColor = metadataTable.gridColor
        root.repaint()
    }

    private fun displayValue(value: Any?): String {
        val maxElements = GgufEditorSettingsState.getInstance().maxArrayElements
        return when (value) {
            is List<*> -> {
                val displayed = value.take(maxElements).joinToString(", ") { displayScalar(it) }
                val suffix = if (value.size > maxElements) ", ..." else ""
                "[$displayed$suffix]"
            }
            else -> displayScalar(value)
        }
    }

    private fun displayScalar(value: Any?): String = when (value) {
        is UByte, is UShort, is UInt, is ULong -> value.toString()
        else -> value?.toString() ?: ""
    }

    private inner class MetadataTableModel : AbstractTableModel() {
        private var rows: List<GgufMetadataEntry> = emptyList()

        fun setLoading() {
            rows = listOf(GgufMetadataEntry("Loading...", GgufValueType.STRING, ""))
            fireTableDataChanged()
        }

        fun setRows(newRows: List<GgufMetadataEntry>) {
            rows = newRows
            fireTableDataChanged()
        }

        override fun getRowCount() = rows.size
        override fun getColumnCount() = 3
        override fun getColumnName(column: Int) = when (column) {
            0 -> "Metadata"
            1 -> "Type"
            else -> "Value"
        }
        override fun isCellEditable(rowIndex: Int, columnIndex: Int) =
            ::gguf.isInitialized && columnIndex == 2
        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = rows[rowIndex].let { row ->
            when (columnIndex) {
                0 -> row.key
                1 -> if (row.type == GgufValueType.ARRAY) "ARRAY<${row.arrayType?.displayName ?: "UNKNOWN"}>" else row.type.displayName
                else -> displayValue(row.value)
            }
        }

        override fun setValueAt(aValue: Any?, rowIndex: Int, columnIndex: Int) {
            if (columnIndex != 2) return
            val row = rows[rowIndex]
            row.value = parseEditedValue(aValue?.toString().orEmpty(), row)
            fireTableRowsUpdated(rowIndex, rowIndex)
        }
    }

    private inner class TensorTableModel : AbstractTableModel() {
        private var rows: List<IndexedTensor> = emptyList()
        private val hidden = mutableSetOf<Int>()
        private val deleted = mutableSetOf<Int>()

        fun setLoading() {
            rows = listOf(IndexedTensor(-1, GgufTensorInfo("Loading...", emptyList(), 0, 0u)))
            fireTableDataChanged()
        }

        fun setRows(newRows: List<IndexedTensor>) {
            rows = newRows.filter { it.index !in deleted && it.index !in hidden }
            fireTableDataChanged()
        }

        fun clearHidden() {
            hidden.clear()
        }

        fun deletedIndexes(): Set<Int> = deleted.toSet()

        override fun getRowCount() = rows.size
        override fun getColumnCount() = 6
        override fun getColumnName(column: Int) = when (column) {
            0 -> "Tensors"
            1 -> "Shape"
            2 -> "Precision"
            3 -> "Offset"
            4 -> "Hide"
            else -> "Delete"
        }
        override fun isCellEditable(rowIndex: Int, columnIndex: Int) =
            ::gguf.isInitialized && columnIndex in setOf(0, 4, 5)
        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = rows[rowIndex].let { row ->
            val tensor = row.tensor
            when (columnIndex) {
                0 -> tensor.name
                1 -> "[${tensor.shape.joinToString(", ")}]"
                2 -> GgmlQuantizationType.display(tensor.dtype)
                3 -> tensor.offset.toString()
                4 -> if (row.index in hidden) "Show" else "Hide"
                else -> "Delete"
            }
        }

        override fun setValueAt(aValue: Any?, rowIndex: Int, columnIndex: Int) {
            val row = rows[rowIndex]
            when (columnIndex) {
                0 -> row.tensor.name = aValue?.toString().orEmpty()
                4 -> {
                    hidden.add(row.index)
                    rows = rows.filterIndexed { index, _ -> index != rowIndex }
                    fireTableDataChanged()
                }
                5 -> {
                    val result = Messages.showYesNoDialog(
                        project,
                        "Remove this tensor from the editor and exclude it from the saved header?",
                        "GGUF Editor",
                        Messages.getQuestionIcon()
                    )
                    if (result == Messages.YES) {
                        deleted.add(row.index)
                        rows = rows.filterIndexed { index, _ -> index != rowIndex }
                        fireTableDataChanged()
                    }
                }
            }
        }
    }

    private fun parseEditedValue(text: String, entry: GgufMetadataEntry): Any? {
        return runCatching {
            if (entry.type == GgufValueType.ARRAY) {
                parseArray(text, entry.arrayType ?: GgufValueType.STRING)
            } else {
                parseScalar(text, entry.type)
            }
        }.getOrElse {
            Messages.showWarningDialog(project, "Could not parse '${entry.key}' as ${entry.type.displayName}. Keeping the previous value.", "GGUF Editor")
            entry.value
        }
    }

    private fun parseArray(text: String, elementType: GgufValueType): List<Any?> {
        val trimmed = text.trim().removePrefix("[").removeSuffix("]")
        if (trimmed.isBlank()) return emptyList()
        return trimmed.split(",").map { parseScalar(it.trim().trim('"'), elementType) }
    }

    private fun parseScalar(text: String, type: GgufValueType): Any? = when (type) {
        GgufValueType.UINT8 -> text.toUInt().toUByte()
        GgufValueType.INT8 -> text.toByte()
        GgufValueType.UINT16 -> text.toUInt().toUShort()
        GgufValueType.INT16 -> text.toShort()
        GgufValueType.UINT32 -> text.toUInt()
        GgufValueType.INT32 -> text.toInt()
        GgufValueType.FLOAT32 -> text.toFloat()
        GgufValueType.BOOL -> text.equals("true", ignoreCase = true)
        GgufValueType.STRING -> text
        GgufValueType.ARRAY -> text
        GgufValueType.UINT64 -> text.toULong()
        GgufValueType.INT64 -> text.toLong()
        GgufValueType.FLOAT64 -> text.toDouble()
    }
}

private data class IndexedTensor(val index: Int, val tensor: GgufTensorInfo)
