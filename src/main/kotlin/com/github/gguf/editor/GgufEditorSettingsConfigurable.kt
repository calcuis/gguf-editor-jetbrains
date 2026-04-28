package com.github.gguf.editor

import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent
import javax.swing.JPanel

class GgufEditorSettingsConfigurable : Configurable {

    private var panel: JPanel? = null
    private val maxArrayElementsField = JBTextField()

    override fun getDisplayName(): String = "GGUF Editor"

    override fun createComponent(): JComponent {
        panel = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("Maximum displayed array elements:"), maxArrayElementsField, 1, false)
            .addTooltip("Arrays longer than this value are truncated in the metadata table.")
            .addComponentFillVertically(JPanel(), 0)
            .panel
        return panel!!
    }

    override fun isModified(): Boolean =
        maxArrayElementsField.text.toIntOrNull() != GgufEditorSettingsState.getInstance().maxArrayElements

    override fun apply() {
        val parsed = maxArrayElementsField.text.toIntOrNull()
        GgufEditorSettingsState.getInstance().maxArrayElements = parsed?.coerceAtLeast(1) ?: 25
    }

    override fun reset() {
        maxArrayElementsField.text = GgufEditorSettingsState.getInstance().maxArrayElements.toString()
    }

    override fun disposeUIResources() {
        panel = null
    }
}
