package com.github.gguf.editor

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import java.io.File
import javax.swing.JFileChooser

class OpenGgufEditorAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = selectedGgufFile(e) ?: chooseGgufFile(project) ?: return
        open(project, file)
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null &&
            (e.place != ActionPlaces.PROJECT_VIEW_POPUP || selectedGgufFile(e) != null)
    }

    companion object {
        fun open(project: Project, file: File) {
            runCatching {
                GgufEditorDialog(project, file).show()
            }.onFailure {
                Messages.showErrorDialog(project, "Failed to open GGUF file:\n${it.message}", "GGUF Editor")
            }
        }

        private fun selectedGgufFile(e: AnActionEvent): File? {
            val virtualFile = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
            if (virtualFile.isDirectory || virtualFile.extension?.lowercase() != "gguf") return null
            return File(virtualFile.path)
        }

        private fun chooseGgufFile(project: Project): File? {
            val chooser = JFileChooser(project.basePath).apply {
                dialogTitle = "Open GGUF File"
                fileFilter = object : javax.swing.filechooser.FileFilter() {
                    override fun accept(file: File): Boolean = file.isDirectory || file.extension.equals("gguf", ignoreCase = true)
                    override fun getDescription(): String = "GGUF files (*.gguf)"
                }
            }
            if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
            return chooser.selectedFile
        }
    }
}
